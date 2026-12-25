from types import SimpleNamespace
import pytest
from app import prex_model_swap as swap


@pytest.mark.parametrize('fails', [False, True])
def test_swap_restores_original_config_and_voice(monkeypatch, fails):
    events = []
    config = {'contextLength': 8192}
    info = SimpleNamespace(model_key='qwen3.5-4b', identifier='qwen3.5-4b')
    original = SimpleNamespace(get_info=lambda: info, get_load_config=lambda: config,
                               unload=lambda: events.append('unload-qwen'))
    def load(key, *args, **kwargs):
        events.append('load-' + key)
        if key == 'gemma':
            if fails:
                raise RuntimeError('SIGABRT')
            return SimpleNamespace(unload=lambda: events.append('unload-gemma'))
        assert kwargs['config'] == config
    client = SimpleNamespace(llm=SimpleNamespace(list_loaded=lambda: [original], load_new_instance=load))
    def post(url, **kwargs):
        events.append(url.rsplit('/', 1)[-1])
        return SimpleNamespace(raise_for_status=lambda: None)
    monkeypatch.setattr(swap.requests, 'post', post)
    def complete(messages):
        assert 'mesa' in messages[-1]['content']
        events.append('answer-qwen')
        return {'content': 'Una mesa.'}, 'qwen3.5-4b'
    def run():
        return swap.describe_with_swap('que ves', 'es', 'kitt', 'http://voice', 'gemma',
                                      lambda *a: ('mesa', 'gemma'), complete, client)
    if fails:
        with pytest.raises(RuntimeError, match='SIGABRT'):
            run()
    else:
        assert run() == ('Una mesa.', 'qwen3.5-4b')
        assert events.index('load-qwen3.5-4b') < events.index('answer-qwen')
    assert events[-2 if fails else -3] == 'load-qwen3.5-4b'
    assert events[-1] == 'resume'
