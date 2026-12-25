from app import prex_alert_search as search


def test_code_only_query_never_transmits_question(monkeypatch):
    from guardian.tessie_mcp import alert_dictionary
    monkeypatch.setattr(alert_dictionary,'lookup_alert',lambda code:None)
    search._CACHE.clear()
    seen=[]
    class Reply:
        content=b'<rss><channel><item><title>BMS_f010 wrong code</title><link>https://example.com</link></item></channel></rss>'
        def raise_for_status(self):pass
    monkeypatch.setattr(search.requests,'get',lambda url,**kwargs:(seen.append(kwargs['params']) or Reply()))
    code=search.requested_code('Mi VIN privado: busca BMS_w010_SW_Neg_Contactor_Drive')
    assert search.lookup(code)['sources']==[]
    assert seen==[{'q':'"BMS_w010_SW_Neg_Contactor_Drive"','format':'rss'}]


def test_local_dictionary_skips_network(monkeypatch):
    from guardian.tessie_mcp import alert_dictionary
    monkeypatch.setattr(alert_dictionary,'lookup_alert',lambda code:{'source':'community','source_url':'https://example.com','definition_original':'Definition'})
    monkeypatch.setattr(search.requests,'get',lambda *a,**k:(_ for _ in ()).throw(AssertionError('network')))
    assert search.lookup('DI_u001')['kind']=='local_dictionary'


def test_no_evidence_does_not_ask_model(monkeypatch):
    monkeypatch.setattr(search,'lookup',lambda code:{'sources':[]})
    assert 'No he encontrado' in search.explain('BMS_w010','karr',lambda *a,**k:1)['answer']


def test_route_all_profiles(client,monkeypatch):
    seen=[]
    monkeypatch.setattr(search,'explain',lambda code,profile,complete:(seen.append(profile) or {'answer':'Referencia comunitaria','sources':[]}))
    for profile in ('prex','kitt','karr'):
        r=client.post('/api/lmstudio/chat',json={'text':'Explica BMS_w010_SW_Neg_Contactor_Drive','profile':profile})
        assert r.status_code==200 and r.json['model']=='guardian-code-search'
    assert seen==['prex','kitt','karr']
