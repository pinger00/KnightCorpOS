"""Decode the explicit full-policy contract for offline conversion only.
No network, NAP publisher, vehicle interface or control eligibility is provided.
"""
import json
import math
import re

from action_candidate import OfflineAction

SCHEMA='prex-policy1000-0.11.1-v1'


def decode(raw):
    if not isinstance(raw,(bytes,str)) or len(raw)>100_000:raise ValueError('bounded snapshot JSON')
    def pairs(items):
        out={}
        for key,value in items:
            if key in out:raise ValueError('duplicate JSON field')
            out[key]=value
        return out
    d=json.loads(raw,object_pairs_hook=pairs)
    if not isinstance(d,dict) or d.get('schema')!=SCHEMA:raise ValueError('explicit schema required')
    if (type(d.get('session')) is not str or not re.fullmatch(r'[A-Za-z0-9_-]{1,80}',d['session'])
            or d.get('local_clock')!='java_nanoTime'):raise ValueError('source/clock declaration')
    if d.get('control_ready') is not False or d.get('capture_clock_verified') is not False:
        raise ValueError('this experimental contract cannot assert physical eligibility')
    fields=('sequence','generation','camera_context','frame_id','capture_ns','observed_ns','queued_ns','started_ns','finished_ns','published_ns')
    for key in fields:
        if type(d.get(key)) is not int or not 0<=d[key]<=2**63-1:raise ValueError('exact nonnegative integer '+key)
    if d['sequence']==0 or d['frame_id']>2**31-1:raise ValueError('identity range')
    if not d['observed_ns']<=d['queued_ns']<=d['started_ns']<=d['finished_ns']<=d['published_ns']:
        raise ValueError('local stage timeline')
    # Sensor capture_ns is deliberately NOT compared to a different clock.
    values=d.get('values')
    if (not isinstance(values,list) or len(values)!=1000
            or any(type(v) not in (float,int) or abs(v)>3.4028234663852886e38 or not math.isfinite(v) for v in values)):
        raise ValueError('1000 finite float32 policy values required')
    d['values']=tuple(values) # caller cannot mutate the accepted input list
    return d


class OfflineSnapshotConsumer:
    def __init__(self,log,*,paired_session):
        if type(paired_session) is not str or not paired_session:raise ValueError('explicit paired source')
        self.session=paired_session;self.action=OfflineAction(log)
        self.context=None;self.last_sequence=self.last_capture=self.last_observed=-1

    def convert(self,raw,*,v_ego,lat_action_t,long_action_t):
        d=decode(raw)
        if d['session']!=self.session:raise ValueError('new source must be explicitly paired')
        context=(d['generation'],d['camera_context'])
        if self.context is not None and context!=self.context:raise ValueError('context change requires explicit reset/requalification')
        if d['sequence']<=self.last_sequence or d['capture_ns']<=self.last_capture or d['observed_ns']<=self.last_observed:
            raise ValueError('duplicate/reordered/retimed input')
        means=self.action.api['np'].asarray(d['values'][:495]).reshape(33,15)
        identity=(self.session,*context,d['sequence'],d['frame_id'],d['capture_ns'])
        out=self.action.convert(identity,means,v_ego=v_ego,lat_action_t=lat_action_t,long_action_t=long_action_t,
                                time_grid=self.action.api['ModelConstants'].T_IDXS)
        self.context=context;self.last_sequence=d['sequence'];self.last_capture=d['capture_ns'];self.last_observed=d['observed_ns']
        return out
