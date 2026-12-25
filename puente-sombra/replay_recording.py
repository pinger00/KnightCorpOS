"""CPU-only replay of saved phone policies, with recorded receipt/clock evidence.

The controller poll grid below is HYPOTHETICAL. No replay result is a new
physical latency measurement. Speed/delay are explicit arithmetic fixtures.
No socket, publisher, phone, Panda, controller engagement or CAN frames.
"""
import argparse,json,hashlib,heapq,math,struct
from dataclasses import asdict
from pathlib import Path
import capnp
from control_mailbox import ClockBounds,MeasuredSpeed,ShadowControlMailbox
from action_candidate import NAP

log=capnp.load(str(NAP/'cereal/log.capnp'))
STEP=10_000_000
# The physical bench read a Float32 CarParams field, not a Python literal .1.
# Reproduce that declared fixture before adding the native .05s horizon offset.
LAT_FIXTURE=struct.unpack('<f',struct.pack('<f',.1))[0]+.05

def bound(session,m):
    return ClockBounds(session,m['lower_ns'],m['upper_ns'],m['valid_from_ns'],m['valid_until_ns'],
        'recorded diagnostic USB bracket with recorded drift allowance; not optical synchronization')

def replay(wire,host,output):
    if output.exists():raise FileExistsError('preserve existing results: '+str(output))
    saved=json.loads(host.read_text());start=saved['state']['start_host_ns']
    clock=[start];events=[];ordinal=0;unique={'immediate':{},'legacy':{}}
    for pairing in saved['state']['clocks']:
        # A best sample can precede the end of the calibration exchange.
        # The new bound is available only AFTER all replies in that exchange.
        available=max(s['host_receive_ns'] for s in pairing['samples'])
        heapq.heappush(events,(available,0,ordinal,pairing['mapping']));ordinal+=1
    for line in wire.read_text().splitlines():
        d=json.loads(line);assert d['response']['control_ready'] is False
        heapq.heappush(events,(d['host_received_ns'],1,ordinal,d));ordinal+=1
        for path in unique:
            p=d['response'][path]
            if p is not None:unique[path].setdefault((p['session'],p['sequence']),p)
    last=max(e[0] for e in events);tick=start
    while tick<=last:
        heapq.heappush(events,(tick,2,ordinal,None));ordinal+=1;tick+=STEP
    m=None;boxes={};records={name:{} for name in unique};cuts=[];renewals=0;polls=0
    for now,kind,_,value in sorted(events):
        clock[0]=now
        if kind==0:
            m=value
            for name,mb in boxes.items():
                if not mb.renew_clock_bounds(bound(mb.session,m)):
                    cuts.append(dict(path=name,at_ns=now,reason=mb.closed_reason))
                else:renewals+=1
        elif kind==1:
            # Even repeated wire snapshots pass through the duplicate check;
            # the consumer itself does not receive a history queue.
            for name in unique:
                packet=value['response'][name]
                if packet is None:continue
                if name not in boxes:
                    assert m is not None
                    boxes[name]=ShadowControlMailbox(log,session=packet['session'],
                        context=(packet['generation'],packet['camera_context']),mapping=bound(packet['session'],m),clock=lambda:clock[0])
                mb=boxes[name];mb.accept(json.dumps(packet,allow_nan=False))
                if mb.closed_reason:cuts.append(dict(path=name,at_ns=now,reason=mb.closed_reason))
        else:
            polls+=1
            for name,mb in boxes.items():
                # Same EXPLICIT fixture as the physical bench, not measured CAN.
                r=mb.consume(MeasuredSpeed(25.,now),lat_action_t=LAT_FIXTURE,long_action_t=.4)
                if mb.closed_reason:cuts.append(dict(path=name,at_ns=now,reason=mb.closed_reason))
                if r is None:continue
                assert not r.invalid_event(log).valid and not r.control_ready
                assert r.checked_ns==now
                assert r.worst_local_age_ns==now-r.observed_ns-r.checked_clock.offset_min_ns
                key=(r.identity[0],r.identity[3])
                records[name].setdefault(key,asdict(r))
    parity={}
    for name in unique:
        actual={tuple(r['identity']):r for r in saved['paths'][name]['records']}
        paired=0;max_curvature_error=0.;max_acceleration_error=0.
        for r in records[name].values():
            recorded=actual.get(tuple(r['identity']))
            if recorded is None:continue
            paired+=1;assert r['policy_sha256']==recorded['sha256']
            max_curvature_error=max(max_curvature_error,abs(r['desired_curvature']-recorded['desired_curvature']))
            # No acceleration in the historical action receipt. Do not invent
            # a comparison, or claim the hypothetical poll grid is identical.
        parity[name]=dict(shared_with_physical_action_receipt=paired,
            max_curvature_abs_difference=max_curvature_error,full_policy_hash_equal=True,
            acceleration_comparison_available=False)
        assert paired>100 and max_curvature_error==0,parity[name]
    result=dict(scope='recorded policies and USB clock/receipt evidence; HYPOTHETICAL100Hz polling, no physical latency measurement',
        wire_sha256=hashlib.sha256(wire.read_bytes()).hexdigest(),
        host_receipt_sha256=hashlib.sha256(host.read_bytes()).hexdigest(),
        inference_run=False,phone_used=False,vehicle_commands=0,control_ready=False,
        speed_fixture_mps=25.,lat_action_t_fixture=LAT_FIXTURE,long_action_t_fixture=.4,
        simulated_polls=polls,successful_clock_renewals=renewals,
        distinct_recorded_inputs={k:len(v) for k,v in unique.items()},
        consumed={k:len(v) for k,v in records.items()},
        counters={k:dict(accepted=v.accepted,converted=v.converted,duplicates=v.duplicate,
            overwritten=v.overwritten,closed_reason=v.closed_reason) for k,v in boxes.items()},
        cuts=cuts,parity=parity,records={k:list(v.values()) for k,v in records.items()})
    assert not cuts,'recorded chronology did not pass: '+repr(cuts[:3])
    output.write_text(json.dumps(result,indent=2,allow_nan=False)+'\n')
    print(json.dumps({k:v for k,v in result.items() if k not in ['records']},indent=2))
    return result

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--wire',type=Path,required=True)
    p.add_argument('--host',type=Path,required=True);p.add_argument('--output',type=Path,required=True)
    a=p.parse_args();replay(a.wire,a.host,a.output)
