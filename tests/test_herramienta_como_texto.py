"""Qwen4 wrote its tool calls as text and the voice read «<tool_call> <function=play_music> …» aloud. The two
answers are the real ones from the log (19:07 and 19:18)."""
import json

from app import prex_realtime as rt

TOOLS = [{"type": "function", "function": {"name": n, "parameters": {"type": "object", "properties": {}}}}
         for n in ("get_development_news", "play_music")]
REAL = ['<tool_call>\n<function=get_development_news>\n</function>\n</tool_call>',
        '<tool_call>\n<function=play_music>\n</function>\n</function>\n</tool_call>']


def test_real_leaks_become_tool_calls_and_say_nothing():
    for text, name in zip(REAL, ("get_development_news", "play_music")):
        message = rt._rescue_text_tool_calls({"role": "assistant", "content": text}, TOOLS)
        assert [c["function"]["name"] for c in message["tool_calls"]] == [name]
        assert message["content"] == ""


def test_parameters_are_read():
    text = '<tool_call>\n<function=play_music>\n<parameter=query>\nBlockchain\n</parameter>\n<parameter=n>\n3\n</parameter>\n</function>\n</tool_call>'
    call = rt._rescue_text_tool_calls({"content": text}, TOOLS)["tool_calls"][0]
    assert json.loads(call["function"]["arguments"]) == {"query": "Blockchain", "n": 3}


def test_tool_not_offered_is_not_called_but_still_not_spoken():
    message = rt._rescue_text_tool_calls({"content": "Vale. <tool_call><function=unlock_car></function></tool_call>"}, TOOLS)
    assert "tool_calls" not in message
    assert message["content"] == "Vale."


def test_voice_never_reads_tool_markup():
    for text in REAL + ["Pongo música. <tool_call>\n<function=play_music>", "</function>\n</tool_call>",
                        "<parameter=query>\nBlockchain\n</parameter>"]:
        spoken = rt._clean_prex_text(text)
        assert "<" not in spoken and "function" not in spoken and "tool_call" not in spoken, spoken
    assert rt._clean_prex_text("Pongo música. <tool_call>\n<function=play_music>") == "Pongo música."


def test_normal_text_untouched():
    assert rt._clean_prex_text("Si 3 < 5, la función sigue igual.") == "Si 3 < 5, la función sigue igual."
