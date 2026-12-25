import run


def test_lmstudio_plan_loads_reloads_or_leaves_alone():
    loaded = [{'identifier': 'qwen3.5-4b', 'modelKey': 'qwen3.5-4b', 'contextLength': 8192, 'parallel': 4}]
    assert run.lmstudio_plan([], 'qwen3.5-4b', 8192, 1) == 'load'
    assert run.lmstudio_plan(loaded, 'qwen3.5-4b', 8192, 1) == 'reload'
    loaded[0]['parallel'] = 1
    assert run.lmstudio_plan(loaded, 'qwen3.5-4b', 8192, 1) == 'ok'
    assert run.lmstudio_plan(loaded, 'qwen3.5-4b', 4096, 1) == 'reload'


def test_orphan_llama_servers_are_only_those_adopted_by_systemd(tmp_path):
    def proc(pid, exe, ppid, comm):
        (tmp_path / str(pid)).mkdir()
        (tmp_path / str(pid) / 'cmdline').write_bytes(exe.encode() + b'\0--model\0x.gguf\0')
        (tmp_path / str(pid) / 'stat').write_text(f'{pid} (x y) S {ppid} 1 1')
        (tmp_path / str(pid) / 'comm').write_text(comm + '\n')
    server = '/home/u/.lmstudio/extensions/backends/llama.cpp/llama-server'
    proc(1, '/usr/lib/systemd/systemd', 0, 'systemd')
    proc(10, '/opt/LM-Studio/lm-studio', 1, 'lm-studio')
    proc(11, server, 10, 'llama-server')     # its daemon is alive
    proc(12, server, 1, 'llama-server')      # the daemon died
    proc(13, '/usr/bin/llama-server', 1, 'llama-server')   # not LM Studio's
    assert run.orphan_llama_servers(tmp_path) == [12]


def test_intent_comes_from_the_model_and_falls_back_to_keywords(monkeypatch):
    from app import prex_realtime as rt
    monkeypatch.setattr(rt, '_lmstudio_completion', lambda *a, **k: ({'content': 'CHARLA'}, 'm'))
    assert rt._needs_tool('Vamos a 18 kilómetros por hora, no hace falta que rebuscamos más.') is False
    assert rt._needs_tool('¿Cuánta batería queda?') is True     # live readings never depend on the model
    monkeypatch.setattr(rt, '_lmstudio_completion', lambda *a, **k: ({'content': 'Acción.'}, 'm'))
    assert rt._needs_tool('ir a casa.') is True

    def down(*a, **k):
        raise RuntimeError('sin modelo')
    monkeypatch.setattr(rt, '_lmstudio_completion', down)
    assert rt._needs_tool('Abre el puerto de carga') is True
    assert rt._needs_tool('¿Qué te parece esta canción?') is False


def test_saved_places(tmp_path, monkeypatch):
    from app import prex_places as places
    monkeypatch.setenv('PREX_DATA_DIR', str(tmp_path))
    shared = []
    monkeypatch.setattr(places, '_share_in_background', shared.append)
    monkeypatch.setattr(places, '_request', lambda method, path: {'latitude': 40.1, 'longitude': 0.7})
    from app import prex_trafico
    monkeypatch.setattr(prex_trafico, 'home_position', lambda: None)
    assert places.navigate_to_place('casa')['enviado'] is False          # explains how to save it
    monkeypatch.setattr(prex_trafico, 'home_position', lambda: (40.13, 0.71))   # Home from Tessie's drives
    assert places.navigate_to_place('casa')['enviado'] is True and shared == ['40.13,0.71']
    shared.clear()
    assert places.save_request('Guarda este sitio como casa.') == 'Guardado: casa es donde está ahora el coche.'
    assert places.navigate_to_place('mi casa')['enviado'] is True and shared == ['40.1,0.7']
    assert places.save_request('Mi trabajo está en Carrer Major 1, Montblanc.') == 'Guardado: trabajo es Carrer Major 1, Montblanc.'
    places.navigate_to_place('al trabajo')
    assert shared[-1] == 'Carrer Major 1, Montblanc'
    assert (tmp_path / 'lugares.json').stat().st_mode & 0o777 == 0o600
    assert places.saved_destination('a casa') == '40.1,0.7' and places.saved_destination('Sitges') == 'Sitges'
    assert places.save_request('Mi casa es muy bonita') is None


def test_other_models_are_unloaded_before_switching():
    """Gemma stayed loaded and Qwen4 failed to load."""
    from run import lmstudio_others
    loaded = [{"identifier": "google/gemma-4-e4b"}, {"identifier": "ud@q2_k_xl", "modelKey": "ud@q2_k_xl"}]
    assert lmstudio_others(loaded, "ud@q2_k_xl") == ["google/gemma-4-e4b"]
    assert lmstudio_others(loaded[1:], "ud@q2_k_xl") == []
