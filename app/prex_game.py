"""Small, deterministic rock-paper-scissors session controller."""
import secrets

MOVES = ('piedra', 'papel', 'tijeras')
BEATS = {'piedra': 'tijeras', 'papel': 'piedra', 'tijeras': 'papel'}


def route(text, session, observe):
    game = session.get('game')
    if text in {'vamos a jugar', 'jugar', 'piedra papel tijeras'}:
        game = {'user': 0, 'prex': 0, 'rounds': 0, 'choice': secrets.choice(MOVES)}
        session['game'] = game
        return 'Jugamos a piedra, papel, tijeras. Ya he elegido. Muestra tu mano y di listo.'
    if not game:
        return None
    if text in {'salir del juego', 'terminar juego', 'dejar de jugar'}:
        session.pop('game', None)
        return 'Partida terminada. Volvemos a conversar.'
    if text == 'marcador':
        return f"Tú {game['user']}, yo {game['prex']}; {game['rounds']} rondas válidas."
    if text == 'otra ronda':
        if not game.get('choice'):
            game['choice'] = secrets.choice(MOVES)
        session['game'] = game
        return 'Jugada fijada. Muestra tu mano y di listo.'
    if text not in {'listo', 'lista', 'ya', 'mira mi mano'}:
        return None
    if not game.get('choice'):
        return 'Di otra ronda para continuar.'
    try:
        gesture = observe().strip().lower().strip('. ')
    except Exception:
        return 'No pude analizar tu mano. La ronda no cuenta; vuelve a decir listo.'
    if gesture not in MOVES:
        return 'No distingo el gesto. La ronda no cuenta; muestra una mano y di listo.'
    choice = game.pop('choice')
    game['rounds'] += 1
    result = 'Empate.'
    if BEATS[gesture] == choice:
        game['user'] += 1
        result = 'Has ganado.'
    elif BEATS[choice] == gesture:
        game['prex'] += 1
        result = 'He ganado.'
    session['game'] = game
    return f'Tú, {gesture}; yo, {choice}. {result} Di otra ronda para continuar.'
