"""Candidate shadow adapter for a *complete* P30 policy, not modelV2/UI.

No socket, process, phone, device, publisher, CAN or steering output. Caller
supplies a bounded, session-specific phone->consumer clock mapping; source
camera age is still unverified. Every produced Event is explicitly INVALID.
The existing native NAP action conversion runs once per consumed identity.
"""
from dataclasses import dataclass,replace
import hashlib
import math
import struct
import threading

from offline_decode import decode,OfflineAction

MAX_NS=2**63-1

def ns(value):
    if type(value) is not int or not 0<=value<=MAX_NS:raise ValueError('exact nonnegative MONOTONIC ns')
    return value

@dataclass(frozen=True)
class ClockBounds:
    """consumer MONO - phone nanoTime, explicit bounds, not inferred at receipt.

    No synchronization protocol is implemented by this artifact. In replay,
    offsets are zero because both operands are the SAME recorded phone clock.
    Neither capture_ns nor wall time is used to construct the mapping.
    """
    session:str
    offset_min_ns:int
    offset_max_ns:int
    valid_from_ns:int
    valid_until_ns:int
    evidence:str

    def __post_init__(self):
        if (type(self.session) is not str or not self.session or type(self.evidence) is not str or not self.evidence.strip() or
                type(self.offset_min_ns) is not int or type(self.offset_max_ns) is not int or
                not -MAX_NS<=self.offset_min_ns<=self.offset_max_ns<=MAX_NS or
                ns(self.valid_from_ns)>ns(self.valid_until_ns)):
            raise ValueError('explicit finite clock pairing and evidence required')

@dataclass(frozen=True)
class MeasuredSpeed:
    mps:float
    received_ns:int  # consumer MONOTONIC; original receipt, never poll time

@dataclass(frozen=True)
class Packet:
    identity:tuple
    context:tuple
    observed_ns:int
    published_ns:int
    values:tuple
    digest:str
    metadata:tuple

@dataclass(frozen=True)
class ShadowAction:
    identity:tuple
    observed_ns:int
    published_ns:int
    consumed_ns:int
    worst_local_age_ns:int
    policy_sha256:str
    desired_curvature:float
    desired_acceleration:float
    should_stop:bool
    control_ready:bool=False
    checked_ns:int=0  # latest read; consumed_ns remains ORIGINAL native conversion
    conversion_clock:ClockBounds=None
    checked_clock:ClockBounds=None
    clock_revision:int=0
    clock_anchor:ClockBounds=None
    clock_anchor_accepted_ns:int=0
    max_clock_drift_ppm:int=0

    def invalid_event(self,log):
        """Native wire type for memory-only tests, never eligible to drive."""
        ev=log.Event.new_message();ev.init('modelV2');ev.valid=False
        ev.logMonoTime=self.consumed_ns
        ev.modelV2.frameId=self.identity[4]
        ev.modelV2.action.desiredCurvature=self.desired_curvature
        ev.modelV2.action.desiredAcceleration=self.desired_acceleration
        ev.modelV2.action.shouldStop=self.should_stop
        return ev

class ShadowControlMailbox:
    """One-slot mailbox. Old packets cannot build a backlog or rejuvenate age.

    Ownership/context/clock expiry latch the adapter closed. Recovery requires
    a new explicitly paired instance and the outer controller reset protocol;
    this class does not authorize or re-arm a physical controller.
    """
    def __init__(self,log,*,session,context,mapping,clock,local_budget_ns=500_000_000,
                 speed_budget_ns=100_000_000,max_clock_width_ns=10_000_000,max_clock_drift_ppm=200):
        if not isinstance(mapping,ClockBounds) or mapping.session!=session:raise ValueError('paired clock required')
        if (type(context) is not tuple or len(context)!=2 or
                any(type(x) is not int or x<0 for x in context)):raise ValueError('explicit context')
        if not callable(clock):raise ValueError('live consumer clock required')
        for v in (local_budget_ns,speed_budget_ns,max_clock_width_ns):ns(v)
        if local_budget_ns==0 or speed_budget_ns==0:raise ValueError('positive experimental budgets')
        if mapping.offset_max_ns-mapping.offset_min_ns>max_clock_width_ns:raise ValueError('clock uncertainty')
        if type(max_clock_drift_ppm) is not int or not 0<=max_clock_drift_ppm<=1000:
            raise ValueError('explicit experimental drift budget, integer0..1000ppm')
        try:anchor_accepted_ns=ns(clock())
        except Exception as exc:raise ValueError('valid consumer clock required at pairing acceptance') from exc
        if not mapping.valid_from_ns<=anchor_accepted_ns<=mapping.valid_until_ns:
            raise ValueError('clock pairing must be live at acceptance')
        self._lock=threading.RLock();self._worker=threading.Lock()
        self.session=session;self.context=context;self._mapping=mapping;self.clock=clock
        self._max_clock_width_ns=max_clock_width_ns;self.clock_revision=0
        self._clock_anchor=mapping;self._max_clock_drift_ppm=max_clock_drift_ppm
        self._clock_anchor_accepted_ns=anchor_accepted_ns
        self.local_budget_ns=local_budget_ns;self.speed_budget_ns=speed_budget_ns
        self._api=OfflineAction(log).api;self._log=log;self._previous=log.ModelDataV2.Action()
        self._latest=None;self._last=None;self._previous_packet=None;self._now=anchor_accepted_ns;self.closed_reason=None
        self.accepted=self.overwritten=self.duplicate=self.reordered=self.converted=0

    @property
    def mapping(self):
        with self._lock:return self._mapping

    @mapping.setter
    def mapping(self,value):
        # Compatibility for the historical diagnostic receiver. A frozen
        # ClockBounds object does not protect replacement of its reference.
        if not self.renew_clock_bounds(value):raise ValueError('clock renewal rejected: '+str(self.closed_reason))

    def renew_clock_bounds(self,value):
        """Replace an overlapping, still-live pairing under the state lock.

        Does not reset source timestamps, cached actions or smoothing. Never
        reopens an expired/invalidated adapter. The transport must still supply
        independently established bounds; arrival time is not a clock pairing.
        """
        with self._lock:
            if self.closed_reason:return False
            try:now=ns(self.clock())
            except Exception:self._cut('invalid_consumer_clock');return False
            old=self._mapping
            if now<self._now:self._cut('consumer_clock_rollback');return False
            self._now=now
            if not old.valid_from_ns<=now<=old.valid_until_ns:
                self._cut('clock_pairing_expired');return False
            if (not isinstance(value,ClockBounds) or value.session!=self.session or
                    value.offset_max_ns-value.offset_min_ns>self._max_clock_width_ns or
                    not value.valid_from_ns<=now<=value.valid_until_ns):
                self._cut('invalid_clock_renewal');return False
            if value.valid_from_ns<old.valid_from_ns:
                self._cut('reordered_clock_renewal');return False
            if max(old.offset_min_ns,value.offset_min_ns)>min(old.offset_max_ns,value.offset_max_ns):
                self._cut('clock_pairing_discontinuity');return False
            # Pairwise overlap alone permits an unbounded ratchet. Compare
            # every renewal to the ORIGINAL anchor, with cumulative elapsed
            # time and an explicit experimental rate budget. Integer arithmetic
            # preserves ns resolution even for offsets near the int64 limit.
            anchor=self._clock_anchor
            # valid_from is declared coverage, not evidence of when this
            # adapter acquired its anchor. Backdating it must not grant drift.
            drift=((now-self._clock_anchor_accepted_ns)*self._max_clock_drift_ppm)//1_000_000
            if (value.offset_max_ns<anchor.offset_min_ns-drift or
                    value.offset_min_ns>anchor.offset_max_ns+drift):
                self._cut('clock_drift_rate');return False
            self._mapping=value;self.clock_revision+=1
            return True

    def _cut(self,reason):
        if self.closed_reason is not None:return
        self.closed_reason=reason;self._latest=None;self._last=None;self._previous_packet=None
        self._previous=self._log.ModelDataV2.Action()

    def invalidate(self,reason='pause_or_reset'):
        with self._lock:self._cut(reason)

    def _check(self,p,*,allow_pending=False,mapping=None):
        if self.closed_reason:return None
        mapping=self._mapping if mapping is None else mapping
        try:now=ns(self.clock())
        except Exception:self._cut('invalid_consumer_clock');return None
        if now<self._now:self._cut('consumer_clock_rollback');return None
        self._now=now
        if not mapping.valid_from_ns<=now<=mapping.valid_until_ns:
            self._cut('clock_pairing_expired');return None
        if p is not None:
            if now<p.published_ns+mapping.offset_min_ns:
                self._cut('certain_future_publication');return None
            # WORST age from original observation, never from receipt/publication.
            age=now-(p.observed_ns+mapping.offset_min_ns)
            if not 0<=age<=self.local_budget_ns:self._cut('source_local_age');return None
            if not allow_pending and now<p.published_ns+mapping.offset_max_ns:
                # Within the paired clock uncertainty interval: retain input
                # but wait until it is definitely published. No latched fault.
                return None
        return now

    def accept(self,raw):
        try:
            d=decode(raw)
            identity=(d['session'],d['generation'],d['camera_context'],d['sequence'],d['frame_id'],d['capture_ns'])
            metadata=tuple(d[k] for k in ('observed_ns','queued_ns','started_ns','finished_ns','published_ns'))
            digest=hashlib.sha256(struct.pack('<1000f',*d['values'])).hexdigest()
            p=Packet(identity,(d['generation'],d['camera_context']),d['observed_ns'],d['published_ns'],d['values'],digest,metadata)
        except (ValueError,TypeError,OverflowError,RecursionError,struct.error):
            with self._lock:self._cut('invalid_contract')
            return False
        with self._lock:
            if self.closed_reason:return False
            if d['session']!=self.session or p.context!=self.context:self._cut('source_or_context_changed');return False
            if self._check(None) is None:return False
            old=self._latest
            if old is not None:
                if p.identity[3]==old.identity[3]:
                    if p!=old:self._cut('identity_equivocation');return False
                    self.duplicate+=1;self._check(old,allow_pending=True);return False
                if p.identity[3]<old.identity[3]:self.reordered+=1;return False
                if p.identity[5]<=old.identity[5] or p.observed_ns<=old.observed_ns:
                    self._cut('source_order_or_retiming');return False
            if self._check(p,allow_pending=True) is None:return False
            if old is not None and (self._last is None or self._last.identity!=old.identity):self.overwritten+=1
            self._latest=p;self.accepted+=1
            return True

    def consume(self,speed,*,lat_action_t,long_action_t,age_compensation=False):
        # age_compensation adds this plan's worst-case age (photo -> now) to the lateral look-ahead, as validated in the
        # simulator (P30 plans ~120-320 ms old: without it NAP weaves and leaves curves; with it, as stock). A second
        # consumer cannot race the native smoothing state. Ingress remains independent while conversion executes outside the
        # state lock.
        if not self._worker.acquire(blocking=False):raise RuntimeError('one controller consumer required')
        try:
            with self._lock:
                mapping=self._mapping
                p=self._latest;now=self._check(p,mapping=mapping)
                if now is None and p is not None and not self.closed_reason and self._last is not None:
                    # The NEWEST input is only pending inside the clock-uncertainty interval. Keep
                    # serving the previous converted action (same rules as a repeated read) instead
                    # of a gap on every new policy; it still expires by its own age.
                    q=self._previous_packet;now=self._now
                    if q is None or q.identity!=self._last.identity:return None
                    # Expired previous action -> plain gap, NOT a latched cut:
                    # the newest input already passed its own age check.
                    if not 0<=now-(q.observed_ns+mapping.offset_min_ns)<=self.local_budget_ns:return None
                    p=q
                if now is None or p is None:return None
                valid_speed=(isinstance(speed,MeasuredSpeed) and type(speed.mps) in (int,float)
                    and math.isfinite(speed.mps) and speed.mps>=0 and type(speed.received_ns) is int
                    and 0<=speed.received_ns<=MAX_NS and 0<=now-speed.received_ns<=self.speed_budget_ns)
                if not valid_speed:self._cut('measured_speed_missing_or_stale');return None
                if any(type(x) not in (int,float) or not math.isfinite(x) or x<=0
                       or x>self._api['ModelConstants'].T_IDXS[-1] for x in (lat_action_t,long_action_t)):
                    self._cut('invalid_action_context');return None
                if self._last is not None and self._last.identity==p.identity:
                    # Fresh read age, unchanged first conversion/publication.
                    # invalid_event keeps the original timestamp; no retiming
                    # and no repeated native smoothing on controller polls.
                    return replace(self._last,checked_ns=now,
                        worst_local_age_ns=now-(p.observed_ns+mapping.offset_min_ns),
                        checked_clock=mapping,clock_revision=self.clock_revision)
                previous=self._previous
                if age_compensation:
                    lat_action_t=lat_action_t+(now-(p.observed_ns+mapping.offset_min_ns))/1e9
                    if lat_action_t>self._api['ModelConstants'].T_IDXS[-1]:self._cut('invalid_action_context');return None
            # Same native function and time grid as the prior inspected adapter.
            means=self._api['np'].asarray(p.values[:495]).reshape(1,33,15)
            action=self._api['get_action_from_model']({'plan':means},previous,lat_action_t,long_action_t,float(speed.mps))
            with self._lock:
                mapping=self._mapping
                now=self._check(p,mapping=mapping)
                if now is None:return None
                # Pause/reset or newer input while conversion ran: do not commit
                # the skipped result or advance smoothing with an unseen policy.
                if self._latest is not p:return None
                if not 0<=now-speed.received_ns<=self.speed_budget_ns:
                    self._cut('speed_expired_during_conversion');return None
                if not all(math.isfinite(x) for x in (action.desiredCurvature,action.desiredAcceleration)):
                    self._cut('nonfinite_action');return None
                result=ShadowAction(p.identity,p.observed_ns,p.published_ns,now,
                    now-(p.observed_ns+mapping.offset_min_ns),p.digest,
                    float(action.desiredCurvature),float(action.desiredAcceleration),bool(action.shouldStop),checked_ns=now,
                    conversion_clock=mapping,checked_clock=mapping,clock_revision=self.clock_revision,
                    clock_anchor=self._clock_anchor,clock_anchor_accepted_ns=self._clock_anchor_accepted_ns,
                    max_clock_drift_ppm=self._max_clock_drift_ppm)
                self._previous=action;self._last=result;self._previous_packet=p;self.converted+=1
                return result
        except Exception:
            with self._lock:self._cut('conversion_failed')
            raise
        finally:self._worker.release()
