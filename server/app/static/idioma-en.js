// Las páginas se escriben en castellano y aquí se pasan al inglés justo al mostrarse. Solo se carga si el idioma de la casa es
// inglés. {} es un hueco. Lo que no está en la tabla (tus frases, los nombres) sale tal cual.
(function () {
  "use strict";
  var TABLA = [
    // arranque y estado
    ["INICIANDO SISTEMAS", "STARTING SYSTEMS"], ["TOCA PARA INICIAR CON SONIDO", "TAP TO START WITH SOUND"], ["PREX: tiempo de espera agotado", "PREX: timed out"],
    ["{} DE NUEVO EN LÍNEA", "{} BACK ONLINE"], ["SIN CONEXIÓN CON {}…", "NO CONNECTION TO {}…"], ["SIN CONEXIÓN CON {}", "NO CONNECTION TO {}"], ["SIN CONEXION CON {}", "NO CONNECTION TO {}"],
    ["Sin conexión con el servidor", "No connection to the server"], ["Sin conexión con {}", "No connection to {}"], ["CONEXIÓN RECUPERADA", "CONNECTION RESTORED"], ["TESLA DESBLOQUEADO", "TESLA UNLOCKED"],
    ["SIN RED · DI «PREPARA AUTO»", "OFFLINE · SAY «PREPARA AUTO»"], ["SIN CONEXIÓN · HABLA Y TE RESPONDO AL VOLVER", "OFFLINE · SPEAK AND I WILL ANSWER WHEN I AM BACK"],
    ["SIN CONEXIÓN · TE RESPONDO AL VOLVER", "OFFLINE · I WILL ANSWER WHEN I AM BACK"], ["SIN RED · AÚN NO HAY MÚSICA COPIADA EN EL MÓVIL", "OFFLINE · NO MUSIC COPIED TO THE PHONE YET"],
    ["{} LOCAL CONECTADO", "{} LOCAL CONNECTED"], ["{} LOCAL DESCONECTADO", "{} LOCAL DISCONNECTED"], ["ESCUCHANDO...", "LISTENING..."], ["TRANSCRIBIENDO...", "TRANSCRIBING..."],
    ["HAS DICHO: {}", "YOU SAID: {}"], ["NO SEGURO: {}", "NOT SURE: {}"], ["NO SE HA DETECTADO VOZ", "NO VOICE DETECTED"], ["No se ha detectado voz", "No voice detected"], ["WHISPER NO PUDO ESCUCHAR", "WHISPER COULD NOT LISTEN"],
    ["ERROR DE VOZ LOCAL", "LOCAL VOICE ERROR"], ["ERROR AL GRABAR EL MICROFONO", "MICROPHONE RECORDING ERROR"], ["ESTE NAVEGADOR NO PERMITE GRABAR", "THIS BROWSER CANNOT RECORD"],
    ["LOCAL NO DISPONIBLE", "LOCAL NOT AVAILABLE"], ["PERFIL LOCAL NO DISPONIBLE", "LOCAL PROFILE NOT AVAILABLE"], ["LM STUDIO NO DISPONIBLE", "LM STUDIO NOT AVAILABLE"], ["OPENAI REMOTO", "OPENAI ONLINE"],
    ["OIDO OPENAI", "HEARING: OPENAI"], ["OIDO LOCAL", "HEARING: LOCAL"], ["MICRO, MUSICA, VOZ Y MOTOR", "MIC, MUSIC, VOICE AND ENGINE"], ["VOLUMEN OCULTO", "VOLUME HIDDEN"],
    ["DIAGNOSTICO DE VOZ ACTIVO", "VOICE DIAGNOSTICS ON"], ["DIAGNOSTICO DE VOZ OCULTO", "VOICE DIAGNOSTICS OFF"], ["TESLA: LEE EL CÓDIGO DE LA PANTALLA", "TESLA: READ THE CODE ON THE SCREEN"],
    ["{}: conectando", "{}: connecting"], ["{}: escuchando", "{}: listening"], ["{}: generando voz", "{}: generating voice"],
    ["ALT + altavoz: cambiar voz Realtime", "ALT + speaker: change Realtime voice"], ["Voz Realtime: {}", "Realtime voice: {}"], ["No se pudo cambiar la voz Realtime", "Could not change the Realtime voice"],
    ["No se ha podido responder", "Could not answer"], ["Voicebox Realtime no está disponible", "Voicebox Realtime is not available"], ["La voz no está disponible", "The voice is not available"],
    ["VoxCPM2 o la voz PREX no estan disponibles", "VoxCPM2 or the PREX voice is not available"], ["La voz {} no esta instalada", "The {} voice is not installed"], ["LM Studio no esta disponible", "LM Studio is not available"],
    ["LM Studio no pudo responder", "LM Studio could not answer"], ["LM Studio no genero una respuesta util", "LM Studio did not give a useful answer"], ["No se pudo generar la voz local", "Could not generate the local voice"],
    ["No se pudo contactar con el servidor PREX", "Could not reach the server"], ["No se pudo ejecutar el comando", "Could not run the command"], ["El navegador no permite reproducir la voz", "The browser does not allow playing the voice"],
    ["Este navegador no permite audio WebRTC", "This browser does not allow WebRTC audio"], ["No se pudo iniciar OpenAI Realtime", "Could not start OpenAI Realtime"],
    ["Whisper ya esta procesando otra grabacion", "Whisper is already processing another recording"], ["La grabacion esta vacia", "The recording is empty"], ["La grabacion es demasiado larga", "The recording is too long"], ["No se ha recibido audio", "No audio was received"],
    ["Faster Whisper local no esta disponible", "Local Faster Whisper is not available"], ["Faster Whisper no esta disponible para transcripcion local", "Faster Whisper is not available for local transcription"], ["Faster Whisper no esta instalado o no pudo arrancar", "Faster Whisper is not installed or could not start"],
    ["VoxCPM2 sigue generando voz; espera antes de reintentar", "VoxCPM2 is still generating voice; wait before trying again"], ["VoxCPM2 no respondió", "VoxCPM2 did not answer"], ["VoxCPM2 rechazó la síntesis (HTTP {})", "VoxCPM2 rejected the request (HTTP {})"],
    ["VoxCPM2 no devolvió un WAV válido o no respondió a tiempo", "VoxCPM2 did not return valid audio or did not answer in time"], ["No hay VoxCPM2 con clonación disponible", "No VoxCPM2 with cloning is available"],
    ["No hay VoxCPM2 con clonación disponible. El modo VoxCPM-0.5B no admite estas voces.", "No VoxCPM2 with cloning is available. VoxCPM-0.5B does not support these voices."], ["Falta la referencia de voz {}", "The {} voice sample is missing"],
    ["La voz de OpenAI no responde: revisa la clave y el saldo", "The OpenAI voice is not answering: check the key and the balance"], ["OPENAI_API_KEY no esta configurada", "OPENAI_API_KEY is not set"],
    ["No se pudo conectar con OpenAI Realtime", "Could not connect to OpenAI Realtime"], ["OpenAI Realtime rechazo la sesion", "OpenAI Realtime rejected the session"], ["Falta la clave de Claude: ponla en el asistente, en «Servicios»", "The Claude key is missing: enter it in the wizard, under “Services”"],
    ["Respuesta local interrumpida", "The local answer was cut off"], ["Autenticacion requerida", "You need to log in"], ["Demasiados intentos. Espera y vuelve a probar.", "Too many attempts. Wait and try again."], ["La consulta supera 4000 caracteres", "The question is longer than 4000 characters"],
    ["El texto debe contener entre 1 y 1200 caracteres", "The text must have between 1 and 1200 characters"], ["La solicitud supera el límite de 25 MB", "The request is over the 25 MB limit"], ["Guardian no disponible; comprueba su arranque.", "Guardian is not available; check that it is running."],
    // voicebox
    ["Voicebox de {}", "{} voicebox"], ["Micro:", "Mic:"], ["Música:", "Music:"], ["Voz:", "Voice:"], ["Motor:", "Engine:"], ["Ayuda: órdenes de voz", "Help: voice commands"], ["Cerrar", "Close"], ["TURBINA", "TURBINE"],
    ["ROJOS", "RED"], ["GLACIAR", "GLACIER"], ["ENTERO", "WHOLE"], ["PARTIDO", "SPLIT"], ["Guardian y Atlas", "Guardian and Atlas"],
    // ayuda
    ["Órdenes de voz", "Voice commands"], ["Botones (por voz: «activa / apaga …»)", "Buttons (by voice: “turn on / turn off …”)"], [": música aleatoria (pulsar otra vez la para)", ": random music (press again to stop it)"], ["(o «turbina»): sonido de turbina", "(or “turbine”): turbine sound"],
    [": sonido del escáner de KITT", ": KITT's scanner sound"], [": efecto de sonido", ": sound effect"], [": tema musical", ": theme music"], [": muestra u oculta el ajuste de sensibilidad", ": shows or hides the sensitivity setting"], [": pantalla completa", ": full screen"],
    ["activa el modo super persecución.", "turns on super pursuit mode."], ["lo desactiva.", "turns it off."], ["indica cuándo está actuando la dirección automática.", "shows when automatic steering is active."],
    ["Con ALT (pulsa ALT y luego el botón)", "With ALT (press ALT, then the button)"], [": cambia de perfil (PREX, KITT, KARR)", ": changes profile (PREX, KITT, KARR)"], [": voz local o en la nube", ": local or online voice"],
    [": sonido de FUEL (turbina o V8 Trans Am); si FUEL está encendido, cambia al momento", ": FUEL sound (turbine or Trans Am V8); if FUEL is on, it changes at once"], [": cerebro local (LM Studio) o en la nube", ": local (LM Studio) or online brain"], [": oído local (Whisper) o en la nube", ": local (Whisper) or online hearing"],
    [": idioma (castellano / inglés)", ": language (Spanish / English)"], ["ALT + altavoz", "ALT + speaker"], [": cambia la voz de la nube", ": changes the online voice"],
    [": volumen propio de la música y de la turbina (el del coche sube y baja todo a la vez: déjalo fijo y ajusta aquí)", ": separate volume for music and turbine (the car's volume moves everything at once: leave it fixed and adjust here)"],
    [": botones NORMAL, AUTO y PURSUIT partidos (barra y bloque, como el salpicadero original) o enteros; cada perfil lo recuerda", ": NORMAL, AUTO and PURSUIT buttons split (bar and block, like the original dashboard) or whole; each profile remembers it"],
    [": panel de Guardian y Atlas", ": Guardian and Atlas panel"], [": diagnóstico de voz: muestra «HAS DICHO: …» con lo que ha transcrito Whisper de cada frase (útil para comprobar que entiende bien las órdenes)", ": voice diagnostics: shows “YOU SAID: …” with what Whisper heard in each sentence (useful to check it understands you)"],
    ["Música", "Music"], ["Pon música", "Play music"], ["siguiente canción", "next song"], ["(o solo «siguiente»),", "(or just “next”),"], ["canción anterior", "previous song"], ["Para la música", "Stop the music"], ["pausa la música", "pause the music"], ["continúa la música", "resume the music"],
    ["Memoria", "Memory"], ["Memoriza que…", "Memorise that…"], ["recuerda que…", "remember that…"], ["apunta que…", "note that…"], ["Olvida que…", "Forget that…"],
    ["Paneles del salpicadero (en el Tesla)", "Dashboard panels (on the Tesla)"], ["Encender", "Turning them on"],
    [": en la app PREX del móvil, Ajustes, «Paneles del salpicadero en el Tesla»; para los datos en directo, «Leer el OBDLink» (con Scan My Tesla cerrado). Se aplica al volver a enviar al Tesla.", ": in the phone app, Settings, “Dashboard panels on the Tesla”; for live data, “Read the OBDLink” (with Scan My Tesla closed). It applies the next time you send to the Tesla."],
    ["Velocidad", "Speed"], ["(arriba a la izquierda): km/h, marcha P R N D, velocidad del cruise, línea de estado (avisos), barras", "(top left): km/h, gear P R N D, cruise speed, status line (warnings), bars"], ["= el coche dirige) y testigos LO, HI, intermitentes, BRAKE, REGEN, CRUISE.", "= the car is steering) and LO, HI, indicator, BRAKE, REGEN and CRUISE lights."],
    ["Revoluciones", "Revs"], ["(arriba a la derecha): rpm ×100 y barras con su cifra: habitáculo, exterior, motor, par, inversor y temperatura de la batería.", "(top right): rpm ×100 and bars with their figure: cabin, outside, motor, torque, inverter and battery temperature."],
    ["Batería y viaje", "Battery and trip"], ["(abajo a la izquierda): % de batería; toca", "(bottom left): battery %; tap"], ["para cambiar el contador;", "to change the counter;"], ["= energía que queda (en TRIP, la gastada en el viaje);", "= energy left (in TRIP, energy used on the trip);"], ["= depósito;", "= tank;"],
    ["= cobertura del coche; fecha y hora, que alternan con la carga; testigos CHARGE, LOCK, DOOR, 12V, TPMS, SENTRY.", "= the car's signal; date and time, alternating with charging; CHARGE, LOCK, DOOR, 12V, TPMS and SENTRY lights."], ["Módulos", "Modules"],
    ["(abajo a la derecha): temperatura de los 16 módulos, con MIN, MAX y Δ. Verde = normal (también caliente tras cargar). Ámbar o rojo = un módulo se separa de los demás o pasa de 50 / 55 °C. Azul = batería fría. Arriba pone", "(bottom right): temperature of the 16 modules, with MIN, MAX and Δ. Green = normal (also warm after charging). Amber or red = one module drifts from the others or goes over 50 / 55 °C. Blue = cold battery. At the top it says"],
    ["CARGANDO", "CHARGING"], ["PREPARANDO", "PREPARING"], ["cuando el coche calienta la batería a propósito.", "when the car is warming the battery on purpose."], ["De dónde salen", "Where the data comes from"],
    [": el OBD del móvil (batería, carga, módulos, velocidad), la panda del portátil (volante, luces, rpm, cruise) y Tessie (puertas, SENTRY, temperaturas; cada minuto). Si un dato no llega o es viejo, sale", ": the phone's OBD (battery, charging, modules, speed), the laptop's panda (wheel, lights, rpm, cruise) and Tessie (doors, SENTRY, temperatures; every minute). If a value does not arrive or is old, it shows"],
    [": nunca un valor antiguo como si fuera de ahora.", ": never an old value as if it were current."], ["Páginas", "Pages"], ["Nombre y voz", "Name and voice"], [": cómo se llama el asistente, cómo suena, que aprenda a oírlo y la voz de KITT, A o B", ": what the assistant is called, how it sounds, teaching it to hear the name, and KITT's voice, A or B"],
    ["Registro de voz", "Voice enrolment"], [": grabar tu voz para que {} te reconozca", ": record your voice so that {} recognises you"], [": lo que recuerdan {}, KITT y KARR", ": what {}, KITT and KARR remember"], ["Otros", "Other"], ["¿Qué ves?", "What do you see?"], ["describe", "describe"], [": mira por la cámara", ": looks through the camera"],
    [": «mira con Guardian qué alertas hay»", ": “check with Guardian which alerts there are”"], ["Llévame a …", "Take me to …"], ["(un sitio o «carrer …, pueblo»): {} corrige la calle y el pueblo con el mapa y te pregunta «¿Envío … al navegador?»; di", "(a place or “street …, town”): {} corrects the street and town with the map and asks “Shall I send … to the navigation?”; say"], ["sí", "yes"],
    ["Guarda este sitio como …", "Save this place as …"], ["(donde está el coche) o", "(where the car is) or"], ["guarda carrer …, pueblo como …", "save street …, town as …"], ["; luego «llévame a …» lo envía sin preguntar.", "; then “take me to …” sends it without asking."], ["¿Qué sitios tengo guardados?", "Which places have I saved?"],
    ["¿Cómo está el tráfico?", "How is the traffic?"], ["¿hay retenciones?", "are there any jams?"], ["¿a qué hora llego?", "what time will I arrive?"],
    [": la ruta del navegador del coche (retraso por tráfico) y las incidencias de Trànsit cercanas. Avisa solo de retenciones, accidentes y cortes que tengas delante, y si el retraso de tu ruta sube", ": the route in the car's navigation (traffic delay) and nearby incidents, in Catalonia. It only warns you about jams, accidents and closures ahead, and if the delay on your route grows"],
    ["{}, marca", "{}, mark"], ["(o «marca este momento»): apunta la hora exacta de algo raro en el viaje para revisarlo luego", "(or “mark this moment”): notes the exact time of something odd on the trip, to review later"],
    // salpicadero
    ["MÓDULO", "MODULE"], ["CELDAS", "CELLS"], ["COCHE", "CAR"], ["AVERIAS", "FAULTS"], ["AVERIAS {}", "FAULTS {}"], ["CELDAS V", "CELLS V"], ["SIN DATO DE CELDAS", "NO CELL DATA"], ["MOTOR", "MOTOR"], ["BATERIA {} kWh", "BATTERY {} kWh"], ["INVERSOR", "INVERTER"], ["BATERIA", "BATTERY"], ["Δ MODULOS", "Δ MODULES"], ["Δ CELDAS", "Δ CELLS"],
    ["Panel de velocidad", "Speed panel"], ["Panel de revoluciones", "Rev counter panel"], ["Autonomía y avisos", "Range and warnings"], ["Módulos de la batería y estado del coche (Guardian)", "Battery modules and car status (Guardian)"], ["Esquema del coche visto desde arriba", "Diagram of the car from above"],
    ["NAP {}° · TÚ {}°", "AUTO {}° · YOU {}°"], ["NO DATA", "NO DATA"], ["EN CARGA O EN MARCHA: SOLO ORIENTATIVO", "CHARGING OR DRIVING: ONLY A GUIDE"], ["COCHE EN REPOSO", "CAR AT REST"], ["SIN INCIDENCIAS · GUARDIAN VIGILANDO", "NO ISSUES · GUARDIAN WATCHING"], ["Guardian no da más detalle de este aviso.", "Guardian gives no more detail on this warning."],
    ["POR QUÉ:", "WHY:"], ["CUÁNTAS:", "HOW MANY:"], ["QUÉ HACER:", "WHAT TO DO:"], ["‹ VOLVER", "‹ BACK"], ["¿SEGURO?", "SURE?"], ["RESUELTO", "FIXED"], ["DESHACER", "UNDO"], ["LECTURA", "READING"], ["LECTURAS", "READINGS"], ["BAJA", "LOW"],
    ["CELDAS EN REPOSO: SIN LECTURAS TODAVIA", "CELLS AT REST: NO READINGS YET"],
    ["CELDAS EN REPOSO: {} mV · LA MAS BAJA, LA {} (MODULO {}) · {} · {} LECTURA", "CELLS AT REST: {} mV · THE LOWEST, NO. {} (MODULE {}) · {} · {} READING"], ["CELDAS EN REPOSO: {} mV · LA MAS BAJA, LA {} (MODULO {}) · {} · {} LECTURAS", "CELLS AT REST: {} mV · THE LOWEST, NO. {} (MODULE {}) · {} · {} READINGS"],
    ["{} · SIN EQUILIBRAR HACE SEMANAS: CARGA LENTA AL 90 % O MAS Y VUELVE A MIRAR", "{} · NOT BALANCED FOR WEEKS: SLOW CHARGE TO 90 % OR MORE AND LOOK AGAIN"], ["1 vez · {}", "once · {}"], ["{} veces · {}", "{} times · {}"], ["{} DE HACE MAS DE UN AÑO, EN GUARDIAN", "{} OVER A YEAR OLD, IN GUARDIAN"],
    ["SIN DATOS DE GUARDIAN", "NO DATA FROM GUARDIAN"], ["SIN AVISOS PENDIENTES", "NO PENDING WARNINGS"], ["PARA EL COCHE PARA MARCARLOS", "STOP THE CAR TO TICK THEM OFF"], ["HISTORIAL EN GUARDIAN", "HISTORY IN GUARDIAN"], ["ABRIR ›", "OPEN ›"], ["SIN CONEXION: NO SE HA GUARDADO", "NO CONNECTION: NOT SAVED"], ["✕ CERRAR", "✕ CLOSE"],
    ["SIN DATOS DEL COCHE", "NO DATA FROM THE CAR"], ["PREXPILOT SIN PLAN", "PREXPILOT HAS NO PLAN"], ["PRESION DE RUEDA BAJA", "LOW TYRE PRESSURE"], ["MODO AUTO ACTIVADO", "AUTO MODE ON"], ["PREXPILOT ENCENDIDO - DOBLE PALANCA PARA ACTIVAR", "PREXPILOT ON - PULL THE STALK TWICE TO ENGAGE"], ["PREXPILOT APAGADO", "PREXPILOT OFF"], ["PREXPILOT DISPONIBLE - DOBLE PALANCA PARA ACTIVAR", "PREXPILOT READY - PULL THE STALK TWICE TO ENGAGE"],
    ["SIN CONEXION CON {} - HACE {} S", "NO CONNECTION TO {} - {} S AGO"], ["SIN CONEXION CON {} - DATOS DEL OBD", "NO CONNECTION TO {} - OBD DATA"], ["COCHE DORMIDO - {}", "CAR ASLEEP - {}"], ["DATOS DE TESSIE DE LAS {}", "TESSIE DATA FROM {}"], ["DATOS DE TESSIE", "TESSIE DATA"], ["{} MENOS DE 1 POR SEG", "{} LESS THAN 1 PER S"], ["{} POR SEG", "{} PER S"],
    // chat
    ["Enviar", "Send"], ["Escribe a {}…", "Write to {}…"], ["Error {}", "Error {}"],
    // nombre y voz
    ["← Volver", "← Back"], ["El nombre del asistente", "The assistant's name"], ["1. Cómo se llama", "1. What it is called"], ["Normalmente, como el coche. Vacío: el de fábrica.", "Usually, the same as the car. Empty: the default name."], ["Nombre", "Name"], ["2. Cómo suena", "2. How it sounds"],
    ["Escúchalo. Si lo dice mal, escríbelo como se pronuncia: «Rayo Blu», «Jálcon»…", "Listen to it. If it says it wrong, spell it the way it is pronounced."], ["Cómo se pronuncia", "How it is pronounced"], ["Escuchar", "Listen"], ["3. Que aprenda a oírlo", "3. Teach it to hear the name"],
    ["Pulsa, di solo el nombre y vuelve a pulsar. Hazlo tres o cuatro veces, mejor en el coche. Aquí queda lo que entiende: si algo no tiene que ver, tócalo para quitarlo.", "Press, say only the name and press again. Do it three or four times, ideally in the car. What it understands stays here: if something is wrong, tap it to remove it."], ["Decir el nombre", "Say the name"], ["Parar", "Stop"], ["Guardar", "Save"],
    ["La voz de KITT en castellano", "KITT's voice in Spanish"], ["Hay dos. Escúchalas y quédate con la que más te guste: se cambia al momento.", "There are two. Listen to them and keep the one you like best: it changes at once."], [": la de siempre, de varias frases de la serie", ": the usual one, from several lines of the series"],
    [": de una sola toma seguida; el tono cambia menos de una frase a otra", ": from a single take; the tone changes less from one sentence to the next"], ["Escuchar la A", "Listen to A"], ["Escuchar la B", "Listen to B"], ["Con la voz por internet de OpenAI no hay A ni B: suenan igual.", "With the online OpenAI voice there is no A or B: they sound the same."],
    ["Quitar {}", "Remove {}"], ["Preparando la voz…", "Preparing the voice…"], ["La voz no está disponible ahora.", "The voice is not available right now."], ["Escribe antes el nombre.", "Type the name first."], ["Guardado: KITT habla con la voz {}.", "Saved: KITT speaks with voice {}."], ["No se ha podido guardar.", "Could not save."],
    ["Este navegador no da acceso al micrófono: abre la página por https o en este mismo equipo.", "This browser gives no access to the microphone: open the page over https or on this same computer."], ["Escuchando…", "Listening…"], ["No he entendido nada. Prueba más cerca.", "I did not catch anything. Try closer."],
    ["He entendido: {}. No guardo {}: se confundiría con otras frases.", "I heard: {}. I am not keeping {}: it could be confused with other phrases."], ["He entendido: {}", "I heard: {}"], ["No se ha podido escuchar.", "Could not listen."], ["No se ha podido escuchar la grabación.", "Could not listen to the recording."], ["No ha llegado sonido.", "No sound arrived."], ["Di el nombre…", "Say the name…"], ["No hay acceso al micrófono.", "No access to the microphone."], ["Guardado. Ya puedes llamarlo {}.", "Saved. You can now call it {}."],
    // registro de voz
    ["{} · Voz", "{} · Voice"], ["← Volver al voicebox", "← Back to the voicebox"], ["Para que {} reconozca al conductor. Las grabaciones y la huella de voz se quedan solo en el PC. No se pide la frase de acceso. Pulsa", "So that {} recognises the driver. The recordings and the voice print stay only on the PC. The access phrase is not asked for. Press"],
    ["Grabar", "Record"], [", lee la frase con voz normal y pulsa", ", read the sentence in a normal voice and press"], [". Con el coche parado.", ". With the car stopped."], ["1. Registro de {} (8 frases)", "1. Enrol {} (8 sentences)"], ["Usa el micrófono y la posición del voicebox.", "Use the voicebox's microphone and position."], ["Registrar mi voz", "Enrol my voice"], ["Volver a registrar mi voz", "Enrol my voice again"],
    ["2. Prueba de {} (10 frases nuevas)", "2. Test {} (10 new sentences)"], ["Las 5 primeras en silencio y las 5 últimas con el ruido habitual (sin música con voces). Cambia un poco la distancia y el volumen.", "The first 5 in silence and the last 5 with the usual noise (no music with voices). Vary the distance and volume a little."], ["3. Otra persona (10 frases)", "3. Someone else (10 sentences)"],
    ["Su voz se compara con la de {} para medir errores; no se crea un perfil suyo y puede pedir que se borre.", "Their voice is compared with {}'s to measure errors; no profile of them is created and they can ask for it to be deleted."], ["La otra persona está de acuerdo", "The other person agrees"], ["4. Grabaciones reproducidas (5)", "4. Played-back recordings (5)"],
    ["Abre esta misma página en otro aparato (PC, portátil…), pulsa", "Open this same page on another device (PC, laptop…), press"], ["Reproducir", "Play"], ["allí con el altavoz frente a este micrófono, y aquí pulsa", "there with its speaker facing this microphone, and here press"], ["a la vez. Mide si una grabación de {} engaña al verificador.", "at the same time. It measures whether a recording of {} fools the verifier."],
    ["5. Resultado", "5. Result"], ["Calcular calibración", "Work out calibration"], ["Borrar grabaciones y puntuaciones", "Delete recordings and scores"], ["Reproduce la prueba {} de {}", "Play test {} of {}"], ["El verificador de voz no está en marcha.", "The voice verifier is not running."], ["El verificador de voz no responde.", "The voice verifier is not answering."],
    ["Grabando…", "Recording…"], ["Guardando…", "Saving…"], ["No se pudo guardar.", "Could not save."], ["Falta el consentimiento de la otra persona.", "The other person's consent is missing."], ["Esa prueba de {} aún no está grabada.", "That test of {} has not been recorded yet."], ["Registrando la voz…", "Enrolling the voice…"], ["Voz registrada. Sigue con la prueba.", "Voice enrolled. Go on with the test."],
    ["¿Borrar todas las grabaciones y sus puntuaciones? La huella registrada se mantiene.", "Delete all the recordings and their scores? The enrolled voice print is kept."], ["Grabaciones borradas.", "Recordings deleted."],
    // memoria
    ["{} · memoria", "{} · memory"], ["{} · MEMORIA", "{} · MEMORY"], ["Última noche", "Last night"], ["Resumen del día", "Summary of the day"], ["Papelera (30 días)", "Bin (30 days)"], ["Sin recuerdos.", "No memories."], ["{} · guardado solo{}", "{} · saved on its own{}"], ["{} · pedido por {} · dijo: «{}»", "{} · asked for by {} · said: “{}”"], ["{} · pedido por {}", "{} · asked for by {}"],
    ["Corregir", "Correct"], ["Corregir recuerdo", "Correct memory"], ["Olvidar", "Forget"], ["¿Olvidar para siempre? {}", "Forget forever? {}"], ["Vacía.", "Empty."], ["{} · retirado {} · se borra {}", "{} · removed {} · deleted on {}"], ["Restaurar", "Restore"], ["Todavía no ha dormido.", "It has not slept yet."], ["Sin resumen todavía.", "No summary yet."], ["Dormir {}", "Put {} to sleep"],
    ["Ya está durmiendo", "Already asleep"], ["Perfil desconocido", "Unknown profile"], ["Identificador no válido", "Invalid identifier"], ["Acción desconocida", "Unknown action"],
    // guardian y atlas
    ["Voicebox continúa siendo el entorno principal. Este panel reúne informes y conocimiento.", "The voicebox is still the main screen. This panel gathers reports and knowledge."], ["Guardian original", "Guardian"], ["Consulta el diagnóstico y descarga su informe PDF. Los datos dependen de la conexión configurada con Tessie.", "See the diagnosis and download its PDF report. The data depends on the Tessie connection you set up."], ["Abrir Guardian recuperado", "Open Guardian"],
    ["Importar datos", "Import data"], ["CSV o JSON de Scan My Tesla o Tessie. Se conserva la fuente y el contenido; esta importación no interpreta averías automáticamente.", "CSV or JSON from Scan My Tesla or Tessie. The source and content are kept; this import does not interpret faults automatically."], ["Fuente", "Source"], ["Fecha de observación (incluye zona horaria si la conoces)", "Date of the reading (include the time zone if you know it)"],
    ["Guardar datos y preparar PDF", "Save data and prepare PDF"], ["Descargar informe de datos", "Download data report"], ["Consultar Atlas", "Search Atlas"], ["Qué quieres recuperar", "What are you looking for"], ["Buscar", "Search"], ["Importando…", "Importing…"], ["Buscando…", "Searching…"], ["Sin resultados.", "No results."], ["No se pudo consultar Atlas", "Could not search Atlas"], ["Datos guardados. Se conserva la procedencia; no se ha inferido un diagnóstico.", "Data saved. Its source is kept; no diagnosis has been inferred."], ["Falta archivo", "The file is missing"],
    // frases del registro de voz, informes de la noche
    ["Hoy salgo con tiempo y revisaré la ruta antes de empezar el viaje.", "I am leaving early today and I will check the route before starting the trip."],
    ["La próxima calle está cerca del puente y después hay una plaza pequeña.", "The next street is close to the bridge and after it there is a small square."],
    ["Quiero escuchar las indicaciones con claridad aunque haya ruido alrededor.", "I want to hear the directions clearly even when there is noise around me."],
    ["El teléfono está colocado en su soporte y la pantalla se ve desde aquí.", "The phone is sitting in its holder and I can see the screen from here."],
    ["Antes de salir comprobaré que llevo las llaves y que la puerta está cerrada.", "Before leaving I will check that I have the keys and that the door is closed."],
    ["Podemos cambiar el recorrido si encontramos tráfico en la carretera principal.", "We can change the route if we find traffic on the main road."],
    ["Esta tarde volveremos por el camino que pasa junto al parque del pueblo.", "This afternoon we will come back along the road that passes by the village park."],
    ["Prefiero una respuesta breve para poder prestar atención a lo que ocurre fuera.", "I prefer a short answer so that I can pay attention to what happens outside."],
    ["Mira la ruta que sale del pueblo y llega hasta la estación más cercana.", "Look at the route that leaves the village and goes to the nearest station."],
    ["Avísame cuando falte poco para llegar al siguiente cruce de la carretera.", "Let me know when we are getting close to the next junction on the road."],
    ["Esta mañana el cielo está despejado y se puede ver la montaña al fondo.", "This morning the sky is clear and you can see the mountain in the distance."],
    ["Guarda esta preferencia para otro día y mantén el volumen como está ahora.", "Save this preference for another day and keep the volume as it is now."],
    ["Necesito saber si la próxima salida queda a la derecha o a la izquierda.", "I need to know whether the next exit is on the right or on the left."],
    ["Hoy podemos seguir recto y parar más adelante para descansar un momento.", "Today we can go straight on and stop further ahead to rest for a moment."],
    ["El asiento está en una posición cómoda y puedo escuchar bien las indicaciones.", "The seat is in a comfortable position and I can hear the directions well."],
    ["Si cambia el tiempo revisaremos el camino antes de continuar con el viaje.", "If the weather changes we will check the road before going on with the trip."],
    ["Dime cuánto falta para llegar y después espera a que vuelva a hablar.", "Tell me how long until we arrive and then wait until I speak again."],
    ["Vamos a preparar el recorrido con calma antes de arrancar y salir de aquí.", "Let us plan the route calmly before we start the car and leave here."],
    ["{} → {} · {} · modelo {}", "{} → {} · {} · model {}"],
    ["Retirados: {}", "Removed: {}"],
    ["Choques con Atlas: {}", "Conflicts with Atlas: {}"],
    ["Errores: {}", "Errors: {}"],
    ["Pendiente:", "Pending:"],
    ["{} · coche: {}", "{} · car: {}"],
    ["SI", "YES"],
    ["HTTPS: SI", "HTTPS: YES"],
    ["WebRTC: SI", "WebRTC: YES"],
    ["MediaDevices: SI", "MediaDevices: YES"],
    ["ERROR: MediaDevices no disponible en este navegador", "ERROR: MediaDevices is not available in this browser"],
    ["Dispositivos de entrada ({}):", "Input devices ({}):"],
    ["ERROR enumerando dispositivos: {}", "ERROR listing devices: {}"],
    ["Error con constrainstas completas: {}", "Error with the full settings: {}"],
    ["ERROR CRÍTICO: {}", "CRITICAL ERROR: {}"],
    ["→ No se encontró ningún micrófono compatible.", "→ No compatible microphone was found."],
    ["→ Verifica que el dispositivo esté conectado y sea detectable por el sistema.", "→ Check that the device is connected and that the system can see it."],
    ["→ En Linux: comprueba fuentes de entrada en PipeWire/PulseAudio.", "→ On Linux: check the input sources in PipeWire/PulseAudio."],
    ["→ En móvil: asegúrate de que Voicebox tenga permisos de micrófono.", "→ On a phone: make sure the voicebox has permission to use the microphone."],
    ["Selecciona un dispositivo primero", "Select a device first"],
    ["→ El dispositivo seleccionado no está disponible.", "→ The selected device is not available."],
    ["→ Intenta otro de la lista o verifica conexiones.", "→ Try another one from the list or check the connections."],
    ["Grabacion reproducida por la salida elegida ({}).", "Recording played through the chosen output ({})."],
    // diagnóstico de audio
    ["PREX - Diagnostico de audio", "PREX - Audio diagnostics"], ["Diagnostico de audio PREX", "PREX audio diagnostics"], ["Conecta el Jabra Speak 510 antes de iniciar la prueba. Si falla un micrófono, prueba con otro de la lista.", "Connect the speakerphone before starting the test. If one microphone fails, try another from the list."], ["1. Enumerar dispositivos", "1. List devices"], ["2. Iniciar microfono", "2. Start microphone"], ["2b. Usar dispositivo seleccionado", "2b. Use selected device"], ["3. Grabar 5 segundos", "3. Record 5 seconds"], ["Detener", "Stop"], ["Esperando prueba...", "Waiting for a test..."], ["Micrófono {}", "Microphone {}"]
  ];
  var limpio = function (s) { return s.replace(/\s+/g, " ").trim(); };
  var exactas = Object.create(null), moldes = [];
  TABLA.forEach(function (p) {
    if (p[0].indexOf("{}") < 0) { exactas[p[0]] = p[1]; return; }
    var re = "^" + p[0].split("{}").map(function (x) { return x.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"); }).join("(.*?)") + "$";
    moldes.push([new RegExp(re), p[1]]);
  });
  TABLA.forEach(function (p) {   // y cada frase suelta de los textos largos
    var a = p[0].split(". "), b = p[1].split(". ");
    if (a.length > 1 && a.length === b.length && p[0].indexOf("{}") < 0) a.forEach(function (x, i) {
      var fin = i < a.length - 1 ? "." : ""; if (exactas[x + fin] === undefined) exactas[x + fin] = b[i] + fin;
    });
  });
  moldes.sort(function (a, b) { return b[0].source.length - a[0].source.length; });   // primero el más concreto
  function traduce(texto) {
    var t = limpio(String(texto)), r = exactas[t];
    for (var i = 0; r === undefined && i < moldes.length; i++) {
      var m = moldes[i][0].exec(t);
      if (m) { var k = 1; r = moldes[i][1].replace(/\{\}/g, function () { return traduce(m[k++]).replace(/(\d),(\d{1,2})(?!\d)/g, "$1.$2"); }); }
    }
    if (r === undefined && t.indexOf(". ") > 0) {   // varias frases seguidas: una a una
      var f = t.split(". ").map(function (x, i, a) { return i < a.length - 1 ? x + "." : x; }), h = f.map(function (x) { var y = traduce(x); return y === x && /\.$/.test(x) && traduce(x.slice(0, -1)) !== x.slice(0, -1) ? traduce(x.slice(0, -1)) + "." : y; });
      if (h.join() !== f.join()) r = h.join(" ");
    }
    if (r === undefined && /\n/.test(texto)) return String(texto).split("\n").map(function (l) { return l.trim() ? traduce(l) : l; }).join("\n");   // informes: línea a línea
    return r === undefined ? texto : (/^\s/.test(texto) ? " " : "") + r + (/\s$/.test(texto) ? " " : "");
  }
  var ATRIBUTOS = ["title", "placeholder", "aria-label", "alt"];
  function atributos(e) { ATRIBUTOS.forEach(function (a) { var v = e.getAttribute(a), r = v && traduce(v); if (r && r !== v) e.setAttribute(a, r); }); }
  function nodo(n) {
    if (n.nodeType === 3) {
      var p = n.parentNode && n.parentNode.nodeName;
      if (p === "SCRIPT" || p === "STYLE" || p === "TEXTAREA") return;
      var r = traduce(n.data); if (r !== n.data) n.data = r;
    } else if (n.nodeType === 1 || n.nodeType === 9 || n.nodeType === 11) {
      if (n.nodeType === 1) atributos(n);
      for (var h = n.firstChild; h; h = h.nextSibling) nodo(h);
    }
  }
  new MutationObserver(function (cambios) {
    cambios.forEach(function (c) {
      if (c.type === "childList") c.addedNodes.forEach(nodo); else if (c.type === "attributes") atributos(c.target); else nodo(c.target);
    });
  }).observe(document, { subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: ATRIBUTOS });
  ["alert", "confirm", "prompt"].forEach(function (f) { var o = window[f]; if (o) window[f] = function (t) { arguments[0] = traduce(t); return o.apply(window, arguments); }; });
  window.prexTraduce = traduce;
  nodo(document);
})();
