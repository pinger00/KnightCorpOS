"""A closing promise («lo apunto para la próxima») must not add a correction to a normal answer."""
from app import prex_realtime as rt
from app.prex_llm_stream import sentence_events


def _say(text):
    events = list(sentence_events(iter([text]), rt._clean_prex_text, rt._claims_unperformed_action,
                                  lambda: rt._no_action_answer('es')))
    return events[-1]['answer']


def test_closing_promise_is_dropped_quietly():
    answer = _say('Puede ser, la cobertura se come a veces un trozo de conversación y me quedo mudo hasta que '
                  'reconecto. Si ha pasado más de una vez, lo apunto para revisar los registros del servidor.')
    assert answer == 'Puede ser, la cobertura se come a veces un trozo de conversación y me quedo mudo hasta que reconecto.'
    answer = _say('Pues bien, me has pillado otra vez. Reconocido y enmienda dada. Si me lo dices, lo apunto para la próxima.')
    assert 'Corrijo' not in answer and answer.endswith('enmienda dada.')


def test_a_claim_with_nothing_before_still_gets_the_correction():
    assert rt._claims_unperformed_action('Si me lo dices, lo apunto para la próxima.')
    assert _say('Si me lo dices, lo apunto para la próxima.').startswith('Corrijo')
