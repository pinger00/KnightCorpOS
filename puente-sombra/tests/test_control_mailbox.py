import copy
import sys
sys.path.insert(0,str(__import__("pathlib").Path(__file__).resolve().parent.parent))
import json
from pathlib import Path
import threading
import unittest
import capnp
from control_mailbox import ClockBounds,MeasuredSpeed,ShadowControlMailbox,OfflineAction

NAP=Path(__file__).resolve().parents[2]/'deps/nap-openpilot'
log=capnp.load(str(NAP/'cereal/log.capnp'))
FIXTURE=Path(__file__).resolve().parent/'policy-fixture.json'

class Tests(unittest.TestCase):
    def setUp(self):
        self.now=140_000_000;self.d=json.loads(FIXTURE.read_text());self.c=self.new()
    def new(self,**kw):
        args=dict(session='unit-session',context=(1,7),
                  mapping=ClockBounds('unit-session',0,0,0,10**12,'same recorded clock fixture'),clock=lambda:self.now)
        args.update(kw);return ShadowControlMailbox(log,**args)
    def raw(self,d=None):return json.dumps(self.d if d is None else d)
    def speed(self):return MeasuredSpeed(25.,self.now)
    def take(self):return self.c.consume(self.speed(),lat_action_t=.15,long_action_t=.4)
    def advance_packet(self,d=None):
        d=copy.deepcopy(d if d is not None else self.d)
        for k in ('observed_ns','queued_ns','started_ns','finished_ns','published_ns','capture_ns'):d[k]+=100_000_000
        d['sequence']+=1;d['frame_id']+=1;return d
    def test_native_action_identical_and_event_invalid_after_wire_roundtrip(self):
        self.assertTrue(self.c.accept(self.raw()));r=self.take();self.assertIsNotNone(r)
        a=OfflineAction(log);means=a.api['np'].asarray(self.d['values'][:495]).reshape(33,15)
        native=a.convert(r.identity,means,v_ego=25.,lat_action_t=.15,long_action_t=.4,time_grid=a.api['ModelConstants'].T_IDXS)
        self.assertEqual(r.desired_curvature,native.desiredCurvature)
        self.assertEqual(r.desired_acceleration,native.desiredAcceleration)
        ev=r.invalid_event(log)
        with log.Event.from_bytes(ev.to_bytes()) as parsed:
            self.assertFalse(parsed.valid);self.assertEqual(parsed.modelV2.frameId,41)
            self.assertEqual(parsed.modelV2.action.desiredCurvature,r.desired_curvature)
        self.assertFalse(r.control_ready)
    def test_age_compensation_adds_plan_age_to_lateral_lookahead(self):
        # Same native conversion, look-ahead = 0.15 s + (now - observed) of this plan
        self.assertTrue(self.c.accept(self.raw()))
        age=(self.now-self.d['observed_ns'])/1e9;self.assertGreater(age,0)
        r=self.c.consume(self.speed(),lat_action_t=.15,long_action_t=.4,age_compensation=True);self.assertIsNotNone(r)
        a=OfflineAction(log);means=a.api['np'].asarray(self.d['values'][:495]).reshape(33,15)
        native=a.convert(r.identity,means,v_ego=25.,lat_action_t=.15+age,long_action_t=.4,time_grid=a.api['ModelConstants'].T_IDXS)
        self.assertAlmostEqual(r.desired_curvature,native.desiredCurvature,places=9)
        plain=self.new();self.assertTrue(plain.accept(self.raw()))
        self.assertNotEqual(plain.consume(self.speed(),lat_action_t=.15,long_action_t=.4).desired_curvature,r.desired_curvature)
    def test_ready_without_any_next_vision_ui_or_modelv2_event(self):
        self.c.accept(self.raw());self.assertIsNotNone(self.take())
        self.assertEqual(self.c.converted,1)
    def test_100_hz_polls_do_not_repeat_smoothing_or_retime(self):
        self.c.accept(self.raw());r=self.take()
        for _ in range(30):
            self.now+=10_000_000
            current=self.take()
            self.assertEqual(current.identity,r.identity)
            self.assertEqual(current.consumed_ns,r.consumed_ns)
            self.assertEqual(current.published_ns,r.published_ns)
            self.assertEqual(current.checked_ns,self.now)
            self.assertEqual(current.worst_local_age_ns,self.now-r.observed_ns)
            self.assertFalse(self.c.accept(self.raw()))
        self.assertEqual(self.c.converted,1);self.assertEqual(self.c.duplicate,30)
        self.assertEqual(r.published_ns,self.d['published_ns'])
    def test_cached_action_expires_from_observation_and_latches(self):
        self.c.accept(self.raw());self.take();self.now=600_000_001
        self.assertIsNone(self.take());self.assertEqual(self.c.closed_reason,'source_local_age')
        self.now=650_000_000
        fresh=self.advance_packet(self.d)
        for _ in range(4):fresh=self.advance_packet(fresh)
        self.assertFalse(self.c.accept(self.raw(fresh)));self.assertIsNone(self.take())
    def test_latest_slot_skips_old_without_advancing_native_smoothing(self):
        self.c.accept(self.raw());d=self.advance_packet();self.now=250_000_000
        self.c.accept(self.raw(d));self.assertEqual(self.c.overwritten,1)
        r=self.take();self.assertEqual(r.identity[3],2);self.assertEqual(self.c.converted,1)
        ref=self.new();ref.accept(self.raw(d))
        self.assertEqual(ref.consume(self.speed(),lat_action_t=.15,long_action_t=.4).desired_curvature,r.desired_curvature)
    def test_reordered_fresh_packet_does_not_replace_latest(self):
        d=self.advance_packet();self.now=250_000_000;self.c.accept(self.raw(d))
        self.assertFalse(self.c.accept(self.raw()));self.assertIsNone(self.c.closed_reason)
        self.assertEqual(self.take().identity[3],2);self.assertEqual(self.c.reordered,1)
    def test_delayed_expired_old_packet_does_not_poison_fresh_latest(self):
        self.c.accept(self.raw());d=self.d
        for _ in range(5):d=self.advance_packet(d)
        self.now=650_000_000;self.assertTrue(self.c.accept(self.raw(d)))
        self.assertFalse(self.c.accept(self.raw()));self.assertIsNone(self.c.closed_reason)
        self.assertEqual(self.take().identity[3],6)
    def test_same_sequence_payload_clock_or_frame_equivocation_latches(self):
        for mutate in ('payload','published_ns','frame_id'):
            with self.subTest(mutate=mutate):
                self.c=self.new();self.c.accept(self.raw());d=copy.deepcopy(self.d)
                if mutate=='payload':d['values'][999]+=1
                else:d[mutate]+=1
                self.assertFalse(self.c.accept(self.raw(d)));self.assertEqual(self.c.closed_reason,'identity_equivocation')
    def test_unknown_session_or_context_cannot_autopair(self):
        for key,value in [('session','foreign'),('generation',2),('camera_context',8)]:
            with self.subTest(key=key):
                self.c=self.new();d=copy.deepcopy(self.d);d[key]=value
                self.assertFalse(self.c.accept(self.raw(d)));self.assertEqual(self.c.closed_reason,'source_or_context_changed')
    def test_consumer_clock_rollback_latches(self):
        self.c.accept(self.raw());self.now-=1;self.assertIsNone(self.take())
        self.assertEqual(self.c.closed_reason,'consumer_clock_rollback')
    def test_future_packet_or_clock_uncertainty_fails_closed(self):
        self.now=self.d['published_ns']-1
        self.c=self.new()
        self.assertFalse(self.c.accept(self.raw()));self.assertEqual(self.c.closed_reason,'certain_future_publication')
    def test_uncertain_publication_is_retained_pending_then_consumed_without_rearm(self):
        self.now=self.d['published_ns']+2_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',0,5_000_000,0,10**12,'uncertain case'))
        self.assertTrue(self.c.accept(self.raw()));self.assertIsNone(self.take())
        self.assertIsNone(self.c.closed_reason);self.assertEqual(self.c.converted,0)
        self.now=self.d['published_ns']+5_000_000
        r=self.take();self.assertIsNotNone(r);self.assertEqual(self.c.converted,1)
    def test_clock_coordinate_shift_preserves_pending_decision(self):
        for delta in (0,5_000_000,10_000_000):
            with self.subTest(delta=delta):
                self.now=self.d['published_ns']+2_000_000-delta
                self.c=self.new(mapping=ClockBounds('unit-session',-delta,5_000_000-delta,0,10**12,'same interval shifted'))
                self.assertTrue(self.c.accept(self.raw()));self.assertIsNone(self.take());self.assertIsNone(self.c.closed_reason)
                self.now+=3_000_000;self.assertIsNotNone(self.take())
    def test_pending_packet_still_expires_from_source_observation(self):
        self.now=self.d['published_ns']+2_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',0,5_000_000,0,10**12,'pending'),local_budget_ns=32_000_000)
        self.assertFalse(self.c.accept(self.raw()));self.assertEqual(self.c.closed_reason,'source_local_age')
    def test_cached_age_updates_but_wire_and_conversion_time_do_not(self):
        self.c.accept(self.raw());first=self.take();self.now+=300_000_000;current=self.take()
        self.assertEqual(current.worst_local_age_ns,340_000_000)
        self.assertEqual(current.checked_ns,self.now)
        self.assertEqual(current.consumed_ns,first.consumed_ns)
        self.assertEqual(current.invalid_event(log).logMonoTime,first.invalid_event(log).logMonoTime)
        self.assertEqual(self.c.converted,1)
    def test_nonzero_clock_bounds_use_worst_age_not_receipt_age(self):
        self.now=1_000_000_000+600_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',1_000_000_000-1,1_000_000_000+1,0,10**12,'explicit test offset'))
        self.assertFalse(self.c.accept(self.raw()));self.assertEqual(self.c.closed_reason,'source_local_age')
    def test_clock_pairing_expiry_latches(self):
        self.c=self.new(mapping=ClockBounds('unit-session',0,0,0,self.now,'explicit fixture'))
        self.c.accept(self.raw());self.now+=1;self.assertIsNone(self.take())
        self.assertEqual(self.c.closed_reason,'clock_pairing_expired')
    def test_clock_mapping_required_and_bounded(self):
        for mapping in (None,ClockBounds('other',0,0,0,10**12,'fixture'),
                        ClockBounds('unit-session',0,10_000_001,0,10**12,'too uncertain')):
            with self.subTest(mapping=mapping),self.assertRaises(ValueError):self.new(mapping=mapping)
    def test_malformed_and_incomplete_payload_latches(self):
        for raw in ('{}',self.raw()[:-1]+',"sequence":1}',self.raw(dict(self.d,values=[0]*999)),
                    self.raw(dict(self.d,control_ready=True)),self.raw(dict(self.d,observed_ns=True))):
            with self.subTest(raw=raw[:40]):
                self.c=self.new();self.assertFalse(self.c.accept(raw));self.assertEqual(self.c.closed_reason,'invalid_contract')
    def test_source_capture_clock_is_identity_not_age(self):
        self.d['capture_ns']=8_000_000_000_000_000_000
        self.assertTrue(self.c.accept(self.raw()));self.assertEqual(self.take().observed_ns,100_000_000)
    def test_stale_or_nonfinite_speed_cuts_even_cached_action(self):
        for speed in (None,MeasuredSpeed(float('nan'),self.now),MeasuredSpeed(25.,self.now+1),
                      MeasuredSpeed(25.,self.now-100_000_001),MeasuredSpeed(-1.,self.now)):
            with self.subTest(speed=speed):
                self.c=self.new();self.c.accept(self.raw());self.take()
                self.assertIsNone(self.c.consume(speed,lat_action_t=.15,long_action_t=.4))
                self.assertEqual(self.c.closed_reason,'measured_speed_missing_or_stale')
    def test_pause_during_native_conversion_discards_action(self):
        self.c.accept(self.raw());fn=self.c._api['get_action_from_model']
        def conversion(*args):self.c.invalidate();return fn(*args)
        self.c._api['get_action_from_model']=conversion
        self.assertIsNone(self.take());self.assertEqual(self.c.converted,0)
    def test_expiry_during_native_conversion_rechecked(self):
        self.c.accept(self.raw());fn=self.c._api['get_action_from_model']
        def conversion(*args):self.now=600_000_001;return fn(*args)
        self.c._api['get_action_from_model']=conversion
        self.assertIsNone(self.take());self.assertEqual(self.c.closed_reason,'source_local_age')
    def test_speed_expires_during_conversion(self):
        self.c.accept(self.raw());fn=self.c._api['get_action_from_model']
        def conversion(*args):self.now+=100_000_001;return fn(*args)
        self.c._api['get_action_from_model']=conversion
        self.assertIsNone(self.take());self.assertEqual(self.c.closed_reason,'speed_expired_during_conversion')
    def test_ingress_does_not_wait_for_conversion_and_newest_wins(self):
        self.c.accept(self.raw());fn=self.c._api['get_action_from_model']
        entered=threading.Event();release=threading.Event();results=[]
        def conversion(*args):
            entered.set()
            if not release.wait(3):raise AssertionError('ingress held behind conversion')
            return fn(*args)
        self.c._api['get_action_from_model']=conversion
        t=threading.Thread(target=lambda:results.append(self.take()));t.start()
        self.assertTrue(entered.wait(3));self.now=250_000_000
        try:self.assertTrue(self.c.accept(self.raw(self.advance_packet())))
        finally:release.set();t.join(3)
        self.assertFalse(t.is_alive());self.assertEqual(results,[None]);self.assertEqual(self.c.converted,0)
        self.c._api['get_action_from_model']=fn;self.assertEqual(self.take().identity[3],2)
    def test_action_context_invalid_cuts(self):
        for delay in (0,-1,float('nan'),float('inf'),True,100):
            with self.subTest(delay=delay):
                self.c=self.new();self.c.accept(self.raw())
                self.assertIsNone(self.c.consume(self.speed(),lat_action_t=delay,long_action_t=.4))
                self.assertEqual(self.c.closed_reason,'invalid_action_context')

    def test_pending_newer_policy_keeps_previous_action_without_reconversion(self):
        self.now=self.d['published_ns']+5_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',0,5_000_000,0,10**12,'pending newer'))
        self.assertTrue(self.c.accept(self.raw()));first=self.take();self.assertIsNotNone(first)
        d2=self.advance_packet();self.now=d2['published_ns']+2_000_000
        self.assertTrue(self.c.accept(self.raw(d2)))
        r=self.take();self.assertIsNotNone(r);self.assertEqual(r.identity,first.identity)
        self.assertEqual(r.consumed_ns,first.consumed_ns);self.assertEqual(r.checked_ns,self.now)
        self.assertEqual(self.c.converted,1);self.assertIsNone(self.c.closed_reason)
        self.now=d2['published_ns']+5_000_000
        r2=self.take();self.assertNotEqual(r2.identity,first.identity);self.assertEqual(self.c.converted,2)
    def test_pending_newer_with_expired_previous_is_gap_not_cut(self):
        self.now=self.d['published_ns']+5_000_000
        self.c=self.new(mapping=ClockBounds('unit-session',0,5_000_000,0,10**12,'pending expired'),local_budget_ns=150_000_000)
        self.assertTrue(self.c.accept(self.raw()));self.assertIsNotNone(self.take())
        d2=self.advance_packet(self.advance_packet())   # 200 ms later
        self.now=d2['published_ns']+2_000_000            # newest still pending
        self.assertGreater(self.now-self.d['observed_ns'],150_000_000)  # previous expired
        self.c.accept(self.raw(d2));self.assertIsNone(self.take());self.assertIsNone(self.c.closed_reason)

if __name__=='__main__':unittest.main(verbosity=2)
