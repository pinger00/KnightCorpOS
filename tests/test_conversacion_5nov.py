"""Fallos de la conversación con PREX."""
import app.prex_realtime as rt


def _battery_call():
    return {'tool_calls': [{'function': {'name': 'get_battery_percentage', 'arguments': '{}'}}]}


def _history(previous_user):
    return [{'role': 'user', 'content': previous_user}, {'role': 'assistant', 'content': 'Vale.'}]


def test_battery_reading_nobody_asked_for_is_dropped():
    for question, previous in [('Pues hazlo.', 'Puede revisar que realmente sea ese motivo.'),
                               ('¿Lo puedes hacer?', 'ahora la pantalla funciona bien'),
                               ('Los datos de si han llegado o han habido problemas de conexión.', '')]:
        message = _battery_call()
        rt._drop_unasked_battery_reading(message, question, _history(previous))
        assert message['tool_calls'] == [], question


def test_battery_reading_kept_when_battery_is_the_topic():
    for question, previous in [('¿Y ahora?', '¿Cuánta batería tengo?'), ('¿Cuánto me queda?', ''),
                               ('¿Qué porcentaje tengo?', ''), ('¿Llegamos a casa?', '')]:
        message = _battery_call()
        rt._drop_unasked_battery_reading(message, question, _history(previous))
        assert len(message['tool_calls']) == 1, question


def test_disabled_car_orders_are_recognised(monkeypatch):
    monkeypatch.setenv('PREX_CONTROLES_PERMITIDOS', 'clima,carga')
    monkeypatch.setenv('CONTROL_ENABLED', 'false')
    assert rt._disabled_physical_order('Cierra el coche.') == 'lock_car'
    assert rt._disabled_physical_order('Cierra la puerta.') == 'lock_car'
    assert rt._disabled_physical_order('No cierres el coche') is None
    assert rt._disabled_physical_order('compruébalo a ver si ahora que veo cerrado manual a ver si lo ves cerrado') is None


def test_lock_enabled_alone_unlock_stays_off(monkeypatch):
    monkeypatch.setenv('PREX_CONTROLES_PERMITIDOS', 'cierre')
    monkeypatch.setenv('CONTROL_ENABLED', 'false')
    tools = rt._chat_tools(rt._tools_for_turn('Cierra el coche.'))
    direct = rt._direct_tool_call('Cierra el coche.', tools)
    assert direct and direct['function']['name'] == 'lock_car'
    assert rt._disabled_physical_order('Cierra el coche.') is None
    assert rt._disabled_physical_order('Abre el coche.') == 'unlock_car'


def test_eh_before_an_order_is_still_a_clear_order():
    from app.prex_tessie_tools import physical_action_requested
    assert physical_action_requested('lock_car', 'Eh, cierra el coche.')
    assert physical_action_requested('lock_car', 'Oye, cierra el coche')
