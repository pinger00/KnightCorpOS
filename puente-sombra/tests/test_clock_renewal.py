"""Failure injection against the real native action helper, never a device."""
import sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from test_control_mailbox import Tests as Base,ClockBounds,MeasuredSpeed,ShadowControlMailbox,log
import unittest,threading
from dataclasses import FrozenInstanceError

# Reuse fixture helpers, not the inherited tests (those run separately).
class RenewalTests(unittest.TestCase):
    setUp=Base.setUp
    new=Base.new
    raw=Base.raw
    take=Base.take
    speed=Base.speed
    advance_packet=Base.advance_packet

    def bounds(self,lo=-1_000_000,hi=1_000_000,**changes):
        args=dict(session='unit-session',offset_min_ns=lo,offset_max_ns=hi,
            valid_from_ns=self.now,valid_until_ns=self.now+1_000_000_000,evidence='explicit renewal fixture')
        args.update(changes)
        return ClockBounds(**args)

    def test_renew_cached_age_and_provenance_not_rejuvenated(self):
        self.c.accept(self.raw());first=self.take();old=self.c.mapping
        self.now+=20_000_000;new=self.bounds()
        self.assertTrue(self.c.renew_clock_bounds(new));r=self.take()
        self.assertEqual(r.identity,first.identity);self.assertEqual(r.consumed_ns,first.consumed_ns)
        self.assertEqual(r.published_ns,first.published_ns);self.assertEqual(r.checked_ns,self.now)
        self.assertEqual(r.worst_local_age_ns,self.now-self.d['observed_ns']+1_000_000)
        self.assertIs(r.conversion_clock,old);self.assertIs(r.checked_clock,new)
        self.assertEqual(r.clock_revision,1);self.assertEqual(self.c.converted,1)
        self.assertIs(first.checked_clock,old)
        self.assertEqual(first.invalid_event(log).logMonoTime,r.invalid_event(log).logMonoTime)
        self.assertFalse(r.control_ready)
        with self.assertRaises(FrozenInstanceError):new.offset_min_ns=-999

    def test_historical_assignment_uses_validated_setter(self):
        old=self.c.mapping;new=self.bounds()
        self.c.mapping=new
        self.assertIs(self.c.mapping,new);self.assertIsNot(self.c.mapping,old)
        self.assertEqual(self.c.clock_revision,1)

    def test_old_expiry_cannot_be_rearmed_by_renewal_without_poll(self):
        self.c=self.new(mapping=ClockBounds('unit-session',0,0,0,self.now,'ends now'))
        self.now+=1
        self.assertFalse(self.c.renew_clock_bounds(self.bounds()))
        self.assertEqual(self.c.closed_reason,'clock_pairing_expired')
        self.assertFalse(self.c.renew_clock_bounds(self.bounds()))
        self.assertEqual(self.c.clock_revision,0)

    def test_pause_cannot_be_rearmed_by_fresh_mapping(self):
        self.c.accept(self.raw());self.take();self.c.invalidate('pause')
        self.assertFalse(self.c.renew_clock_bounds(self.bounds()))
        self.assertIsNone(self.take());self.assertEqual(self.c.closed_reason,'pause')

    def test_invalid_renewals_reject_and_clear_cached_action(self):
        factories=[
            lambda:None,lambda:self.bounds(session='foreign'),
            lambda:self.bounds(0,10_000_001),
            lambda:self.bounds(valid_from_ns=self.now+1),
            lambda:self.bounds(valid_until_ns=self.now-1,valid_from_ns=0)]
        for factory in factories:
            with self.subTest(factory=factory):
                self.c=self.new();self.c.accept(self.raw());self.take()
                self.assertFalse(self.c.renew_clock_bounds(factory()))
                self.assertEqual(self.c.closed_reason,'invalid_clock_renewal')
                self.assertIsNone(self.take());self.assertEqual(self.c.converted,1)

    def test_setter_cannot_silently_accept_unpaired_value(self):
        with self.assertRaises(ValueError):self.c.mapping=self.bounds(session='foreign')
        self.assertEqual(self.c.closed_reason,'invalid_clock_renewal')

    def test_old_calibration_is_not_a_new_pairing(self):
        self.c.renew_clock_bounds(self.bounds())
        self.now+=1
        self.assertFalse(self.c.renew_clock_bounds(self.bounds(valid_from_ns=0)))
        self.assertEqual(self.c.closed_reason,'reordered_clock_renewal')

    def test_contradictory_live_bounds_latch_closed(self):
        self.assertFalse(self.c.renew_clock_bounds(self.bounds(1,2)))
        self.assertEqual(self.c.closed_reason,'clock_pairing_discontinuity')

    def test_external_setter_waits_for_validation_lock(self):
        self.c.accept(self.raw());first=self.take();new=self.bounds()
        started=threading.Event();done=threading.Event();errors=[]
        def renew():
            started.set()
            try:self.c.mapping=new
            except Exception as e:errors.append(e)
            finally:done.set()
        with self.c._lock:
            t=threading.Thread(target=renew);t.start()
            self.assertTrue(started.wait(1));self.assertFalse(done.wait(.02))
            r=self.take();self.assertEqual(r.clock_revision,0)
            self.assertIs(r.checked_clock,first.checked_clock)
        t.join(1);self.assertFalse(t.is_alive());self.assertFalse(errors)
        self.assertIs(self.take().checked_clock,new)

    def test_renewal_does_not_block_behind_native_conversion(self):
        self.c.accept(self.raw());native=self.c._api['get_action_from_model']
        entered=threading.Event();release=threading.Event();results=[]
        def conversion(*args):
            entered.set()
            if not release.wait(2):raise AssertionError('renewal blocked behind native computation')
            return native(*args)
        self.c._api['get_action_from_model']=conversion
        t=threading.Thread(target=lambda:results.append(self.take()));t.start()
        self.assertTrue(entered.wait(1));new=self.bounds()
        try:self.assertTrue(self.c.renew_clock_bounds(new))
        finally:release.set();t.join(2)
        self.assertFalse(t.is_alive());self.assertEqual(len(results),1)
        self.assertIsNotNone(results[0]);self.assertIs(results[0].conversion_clock,new)
        self.assertEqual(results[0].clock_revision,1);self.assertEqual(self.c.converted,1)

    def test_wider_bounds_can_expire_conversion_without_committing(self):
        self.c=self.new(local_budget_ns=42_000_000)
        self.c.accept(self.raw());native=self.c._api['get_action_from_model']
        def conversion(*args):
            self.assertTrue(self.c.renew_clock_bounds(self.bounds(-5_000_000,5_000_000)))
            return native(*args)
        self.c._api['get_action_from_model']=conversion
        self.assertIsNone(self.take())
        self.assertEqual(self.c.closed_reason,'source_local_age');self.assertEqual(self.c.converted,0)

    def pending(self):
        self.now=self.d['published_ns']+5_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',0,5_000_000,0,10**12,'pending clock'))
        self.c.accept(self.raw());first=self.take()
        d=self.advance_packet();self.now=d['published_ns']+2_000_000
        self.c.accept(self.raw(d))
        return first

    def test_pending_cache_still_requires_fresh_measured_speed(self):
        self.pending()
        self.assertIsNone(self.c.consume(MeasuredSpeed(25.,self.now-100_000_001),lat_action_t=.15,long_action_t=.4))
        self.assertEqual(self.c.closed_reason,'measured_speed_missing_or_stale')

    def test_pending_cache_is_invalidated_by_source_context_change(self):
        self.pending();d=self.advance_packet();d['camera_context']+=1
        self.assertFalse(self.c.accept(self.raw(d)));self.assertIsNone(self.take())
        self.assertEqual(self.c.closed_reason,'source_or_context_changed')

    def test_bad_consumer_clocks_cut_on_validation_or_renewal(self):
        for wrong in [-1,True,float('nan')]:
            for operation in ['consume','renew']:
                with self.subTest(wrong=wrong,operation=operation):
                    self.c=self.new();self.c.accept(self.raw());self.take()
                    self.c.clock=lambda:wrong
                    if operation=='consume':self.assertIsNone(self.take())
                    else:self.assertFalse(self.c.renew_clock_bounds(self.bounds()))
                    self.assertEqual(self.c.closed_reason,'invalid_consumer_clock')

    def test_cached_action_cannot_bypass_invalid_action_context(self):
        self.c.accept(self.raw());self.take()
        self.assertIsNone(self.c.consume(self.speed(),lat_action_t=float('nan'),long_action_t=.4))
        self.assertEqual(self.c.closed_reason,'invalid_action_context')

    def test_pending_cached_action_cannot_bypass_invalid_action_context(self):
        self.pending()
        self.assertIsNone(self.c.consume(self.speed(),lat_action_t=.15,long_action_t=0))
        self.assertEqual(self.c.closed_reason,'invalid_action_context')

    def test_deep_invalid_json_clears_previous_action(self):
        self.c.accept(self.raw());self.take()
        self.assertFalse(self.c.accept('{"unknown":'+'['*1500+'0'+']'*1500+'}'))
        self.assertIsNone(self.take());self.assertEqual(self.c.closed_reason,'invalid_contract')

    def test_clock_drift_chain_is_bounded_from_original_anchor(self):
        self.c=self.new(mapping=ClockBounds('unit-session',0,2_000_000,0,10**12,'initial anchor'))
        accepted=0
        for i in range(1,201):
            self.now+=1_000_000
            if not self.c.renew_clock_bounds(self.bounds(i*1_000_000,(i+2)*1_000_000)):break
            accepted+=1
        self.assertLess(accepted,200)
        self.assertEqual(self.c.closed_reason,'clock_drift_rate')
        self.assertFalse(self.c.renew_clock_bounds(self.bounds()))

    def test_declared_slow_drift_can_continue_beyond_initial_width(self):
        self.c=self.new(mapping=ClockBounds('unit-session',0,100_000,self.now,10**12,'initial anchor'),max_clock_drift_ppm=200)
        for i in range(1,101):
            self.now+=1_000_000_000
            self.assertTrue(self.c.renew_clock_bounds(self.bounds(i*100_000,(i+1)*100_000)))
        self.assertIsNone(self.c.closed_reason);self.assertEqual(self.c.clock_revision,100)

    def test_zero_drift_budget_retains_original_interval(self):
        self.c=self.new(mapping=ClockBounds('unit-session',0,100,self.now,10**12,'initial'),max_clock_drift_ppm=0)
        self.assertTrue(self.c.renew_clock_bounds(self.bounds(50,150)))
        self.now+=1
        self.assertTrue(self.c.renew_clock_bounds(self.bounds(100,200)))
        self.now+=1
        self.assertFalse(self.c.renew_clock_bounds(self.bounds(150,250)))
        self.assertEqual(self.c.closed_reason,'clock_drift_rate')

    def test_drift_limits_keep_ns_resolution_near_int64_offset(self):
        base=2**63-101
        self.c=self.new(mapping=ClockBounds('unit-session',base,base+2,self.now,self.now+10_000,'large offset'))
        for shift in [1,2]:
            self.now+=1
            self.assertTrue(self.c.renew_clock_bounds(self.bounds(base+shift,base+shift+2)))
        self.now+=1
        self.assertFalse(self.c.renew_clock_bounds(self.bounds(base+3,base+5)))
        self.assertEqual(self.c.closed_reason,'clock_drift_rate')

    def test_drift_budget_is_explicit_bounded_integer(self):
        for value in [True,-1,1001,float('nan'),200.5]:
            with self.subTest(value=value),self.assertRaises(ValueError):self.new(max_clock_drift_ppm=value)

    def test_first_cut_reason_survives_later_failures(self):
        self.c.invalidate('pause')
        def broken_clock():raise AssertionError('closed adapter must not query clock')
        self.c.clock=broken_clock
        self.assertIsNone(self.take());self.c.invalidate('later_reset')
        self.assertFalse(self.c.accept('{'))
        self.assertEqual(self.c.closed_reason,'pause')

    def test_backdated_anchor_cannot_grant_drift_credit(self):
        self.now=1_000_000_000_000  # 1000s uptime, not 1000s measured anchor age
        self.c=self.new(mapping=ClockBounds('unit-session',0,2_000_000,0,10**15,'declared since boot'))
        accepted=0
        for i in range(1,202):
            self.now+=1_000_000
            if not self.c.renew_clock_bounds(self.bounds(i*1_000_000,(i+2)*1_000_000)):break
            accepted+=1
        self.assertEqual(accepted,2)
        self.assertEqual(self.c.closed_reason,'clock_drift_rate')

    def test_constructor_requires_mapping_live_at_actual_acceptance(self):
        for mapping in [self.bounds(valid_from_ns=self.now+1),
                        self.bounds(valid_from_ns=0,valid_until_ns=self.now-1)]:
            with self.subTest(mapping=mapping),self.assertRaisesRegex(ValueError,'live at acceptance'):
                self.new(mapping=mapping)

    def test_constructor_rejects_bad_clock_before_any_data(self):
        def broken():raise RuntimeError('missing monotonic clock')
        for clock in [lambda:-1,lambda:True,lambda:float('nan'),broken]:
            with self.subTest(clock=clock),self.assertRaisesRegex(ValueError,'valid consumer clock required'):
                self.new(clock=clock)

    def test_rollback_from_constructor_to_first_acceptance_cuts(self):
        self.now-=1
        self.assertFalse(self.c.accept(self.raw()))
        self.assertEqual(self.c.closed_reason,'consumer_clock_rollback')

    def test_anchor_acceptance_time_is_preserved_in_receipts(self):
        initial=self.now
        self.c.accept(self.raw());first=self.take()
        self.assertEqual(first.clock_anchor_accepted_ns,initial)
        self.now+=10_000_000
        self.assertTrue(self.c.renew_clock_bounds(self.bounds()))
        cached=self.take()
        self.assertEqual(cached.clock_anchor_accepted_ns,initial)
        self.assertEqual(cached.consumed_ns,first.consumed_ns)

del Base  # imported fixture owner is tested separately, not counted twice
if __name__=='__main__':unittest.main(verbosity=2)
