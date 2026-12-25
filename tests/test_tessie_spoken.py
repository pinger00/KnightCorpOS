from app import prex_tessie_tools as tools


def test_battery_tools_hand_the_model_speakable_figures(monkeypatch):
    monkeypatch.setattr(tools, 'get_battery_percentage', lambda: {'battery_level': 38, 'timestamp': 1790715857})
    monkeypatch.setattr(tools, 'get_battery_range', lambda: {'battery_range': 160.66, 'unit': 'km', 'timestamp': 1790715857})
    level = tools.execute_realtime_tessie_tool('get_battery_percentage', {})
    assert level == {'porcentaje_bateria': 38, 'frase': 'El coche tiene un 38 % de batería.'}
    assert 'timestamp' not in level
    assert tools.execute_realtime_tessie_tool('get_battery_range', {})['autonomia_km'] == 161
