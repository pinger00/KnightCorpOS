package ai.flow.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Los textos se escriben en español en todo el programa y se traducen aquí, justo al enseñarlos, según el idioma del
 * teléfono: el control y la dirección no saben de idiomas. Español también para catalán, gallego y vasco; para
 * los demás, inglés. Un texto que no esté en la tabla sale tal cual. Las frases habladas las elige Android solo:
 * res/raw (inglés) y res/raw-es.
 */
public final class Idioma {
    private Idioma() {}
    public static final String ACTUAL = elegir(Locale.getDefault().getLanguage());

    static String elegir(String l) {
        switch (l == null ? "" : l) {
            case "es": case "ca": case "gl": case "eu": return "es";
            default: return "en";
        }
    }

    /** {español, inglés}; {} es un hueco: un número, un lado… (lo que cae dentro también se traduce). */
    static final String[][] TABLA = {
        // --- mientras conduce
        {"TOMA EL CONTROL", "TAKE CONTROL"},
        {"PrexPilot suelta", "PrexPilot is letting go"},
        {"Demasiado calor: PrexPilot suelta", "Too hot: PrexPilot is letting go"},
        {"La dirección no obedece a NAP", "The steering is not obeying PrexPilot"},
        {"PON LAS MANOS EN EL VOLANTE", "PUT YOUR HANDS ON THE WHEEL"},
        {"Pon las manos en el volante", "Put your hands on the wheel"},
        {"Sin manos {} s: bajando el crucero", "Hands off for {} s: lowering the cruise speed"},
        {"Sin manos {} s", "Hands off for {} s"},
        {"PrexPilot caliente", "PrexPilot is hot"},
        {"Si sigue subiendo soltará", "If it gets hotter it will let go"},
        {"Modelo lento", "Model running slow"},
        {"Puede soltar en cualquier momento", "It may let go at any moment"},
        {"Crucero", "Cruise control"},
        {"Botón del crucero apagado: la velocidad no se toca", "Cruise button is off: speed is not adjusted"},
        {"El crucero del coche está en fallo: espera unos segundos", "The car's cruise control has a fault: wait a few seconds"},
        {"Por debajo de 30 km/h el crucero no se pone", "Cruise control does not engage below 30 km/h"},
        {"El crucero no se ha puesto: ponlo tú con la palanca", "Cruise did not engage: set it yourself with the stalk"},
        {"CRUCERO · sin cámara", "CRUISE · no camera"},
        {"CRUCERO · marca tu velocidad", "CRUISE · set your speed"},
        {"CRUCERO · FRENA TÚ · {} de {}", "CRUISE · BRAKE NOW · {} of {}"},
        {"CRUCERO · siguiendo a {} de {}", "CRUISE · following at {} of {}"},
        {"CRUCERO · volviendo a {} ({})", "CRUISE · back to {} ({})"},
        {"CRUCERO solo mira · sin cámara", "CRUISE watching · no camera"},
        {"CRUCERO solo mira · marca tu velocidad", "CRUISE watching · set your speed"},
        {"CRUCERO solo mira · FRENA TÚ · {} de {}", "CRUISE watching · BRAKE NOW · {} of {}"},
        {"CRUCERO solo mira · bajaría a {} de {}", "CRUISE watching · would drop to {} of {}"},
        {"CRUCERO solo mira · volvería a {} ({})", "CRUISE watching · would return to {} ({})"},
        {"CRUCERO solo mira · {}", "CRUISE watching · {}"},
        {"CRUCERO · {}", "CRUISE · {}"},
        {"Cámara tapada", "Camera covered"},
        {"La imagen está a oscuras: despeja el objetivo", "The image is dark: clear the lens"},
        {"Cámara tapada o sucia", "Camera covered or dirty"},
        {"Parte de la carretera no cambia: limpia el cristal o el objetivo", "Part of the road is not changing: clean the glass or the lens"},
        // --- por qué no se activa
        {"NAP no engancha", "PrexPilot will not engage"},
        {"PrexPilot preparado", "PrexPilot ready"},
        {"Doble tirón otra vez para conducir", "Pull the stalk twice again to drive"},
        {"La panda ha fallado: doble tirón para reintentar", "The panda failed: pull the stalk twice to retry"},
        {"Sin conexión con el coche (panda)", "No connection to the car (panda)"},
        {"No conduce: {}", "Not driving: {}"},
        {"EPAS sin parche verificado", "steering firmware not patched or not verified"},
        {"registro del parche ilegible", "the patch record cannot be read"},
        {"registro del parche no válido", "the patch record is not valid"},
        {"sin armar (falta nap-conducir)", "driving is not enabled (nap-conducir missing)"},
        {"panda distinta de la del parche", "this is not the panda used for the patch"},
        {"sin panda", "no panda"}, {"permiso", "allow USB"}, {"sin datos", "no data"}, {"reconecta", "reconnect"}, {"apagado", "off"}, {"parado", "stopped"}, {"dormido", "asleep"},
        {"Faltan datos del coche (CAN)", "Missing data from the car (CAN)"},
        {"Pon la marcha D", "Shift to D"},
        {"Hay una puerta o el maletero abiertos", "A door or the boot is open"},
        {"El crucero del coche está en fallo", "The car's cruise control has a fault"},
        {"La dirección no responde", "The steering is not responding"},
        {"Agarras el volante demasiado fuerte", "You are holding the wheel too hard"},
        {"Demasiado calor", "Too hot"},
        {"El modelo va lento", "The model is running slow"},
        {"NAP espera: recalculando el centro del volante", "Please wait: recalculating the wheel centre"},
        {"Demasiado rápido para NAP", "Too fast for PrexPilot"},
        {"NAP no lo ha aceptado", "PrexPilot did not accept it"},
        // --- calibración y colocación del móvil
        {"Cámara mal colocada: recolócala", "Camera badly placed: reposition it"},
        {"Calibrando la cámara {} %: conduce recto a más de 25 km/h", "Calibrating the camera {} %: drive straight above 25 km/h"},
        {"Calibrando el volante", "Calibrating the wheel"},
        {"conduce recto a más de 50 km/h unos minutos", "drive straight above 50 km/h for a few minutes"},
        {"Volante calibrado", "Wheel calibrated"}, {"{} (antes {})", "{} (was {})"},
        {"Calibración del volante sin terminar", "Wheel calibration not finished"},
        {"faltan rectas a más de 50 km/h", "it needs straight road above 50 km/h"},
        {"Calibrado ✓", "Calibrated ✓"},
        {"Calibrando {} % · conduce recto a mas de 25 km/h", "Calibrating {} % · drive straight above 25 km/h"},
        {"Calibracion guardada: pendiente de verificar", "Saved calibration: not verified yet"},
        {"Calibracion: sin mediciones recientes", "Calibration: no recent measurements"},
        {"Calibracion no valida: aun sin medida de la orientacion", "Calibration not valid: orientation not measured yet"},
        {"Calibracion no valida: el movil mira demasiado hacia la {}", "Calibration not valid: the phone points too far {}"},
        {"Calibracion no valida: el movil mira demasiado hacia {}", "Calibration not valid: the phone points too far {}"},
        {"Calibracion no valida: revisa el soporte en parado", "Calibration not valid: check the mount while parked"},
        {"En parado, empuja el lado {} del movil {} hacia el cristal", "While parked, push the {} side of the phone {} towards the glass"},
        {"En parado, inclina la parte de arriba {} hacia ti", "While parked, tilt the top edge {} towards you"},
        {"En parado, inclina la parte de arriba {} hacia el cristal", "While parked, tilt the top edge {} towards the glass"},
        {"Bien colocado, pero justo en el limite: si puedes, empuja el lado {} {} hacia el cristal", "Well placed, but right at the limit: if you can, push the {} side {} towards the glass"},
        {"Orientacion dentro del rango: no ajustes el soporte", "Orientation within range: leave the mount alone"},
        {"Orientacion guardada: pendiente de verificar", "Saved orientation: not verified yet"},
        {"Orientacion: sin mediciones recientes", "Orientation: no recent measurements"},
        {"Orientacion: midiendo, no muevas el soporte", "Orientation: measuring, do not move the mount"},
        {"Soporte ajustado: lo estoy midiendo, conduce recto unos minutos", "Mount adjusted: measuring it, drive straight for a few minutes"},
        {"Al reves: llevas {} hacia la {}. Gira el movil hacia la {}", "Wrong way: you have turned {} to the {}. Turn the phone to the {}"},
        {"Te has pasado: llevas {} y basta con {}. Vuelve un poco hacia la {}", "Too far: you have turned {} and {} is enough. Go back a little to the {}"},
        {"Giro hecho: {} hacia la {} ✓  Se comprobara al conducir", "Turn done: {} to the {} ✓  It will be checked while driving"},
        {"Gira el movil hacia la {}: llevas {} de {}", "Turn the phone to the {}: {} of {}"},
        {"derecha", "right"}, {"izquierda", "left"}, {"derecho", "right"}, {"izquierdo", "left"},
        {"arriba", "up"}, {"abajo", "down"},
        {"Nivel: lado {} {} mas alto", "Level: {} side {} higher"},
        {"Nivel: recto ✓", "Level: straight ✓"},
        {"Azul: ultima posicion buena. Mueve el movil hasta que encaje", "Blue: last good position. Move the phone until it matches"},
        // --- estado
        {"PrexPilot no disponible", "PrexPilot unavailable"},
        {"Esperando a que arranque el control", "Waiting for the controls to start"},
        {"Control arrancando...", "Controls starting..."},
        {"Sin coche: solo observacion", "No car: watching only"},
        {"Movil sin carga: reconecta el cable al parar", "Phone not charging: reconnect the cable when you stop"},
        {"Colocando el movil · NAP dormido (doble tiron para despertar)", "Placing the phone · PrexPilot asleep (pull the stalk twice to wake)"},
        {"Dormido: doble tiron para despertar", "Asleep: pull the stalk twice to wake"},
        {"Pausa por temperatura y por estar parado", "Paused: temperature and parked"},
        {"Pausa por temperatura", "Paused: temperature"}, {"Pausa por estar parado", "Paused: parked"},
        {"Vision en pausa", "Vision paused"}, {"Modelo en pausa", "Model paused"},
        {"BANCO: imagen de camara oculta", "BENCH: camera image hidden"},
        {"SIN CAN", "NO CAN"}, {"SIN COCHE", "NO CAR"}, {"NO VALIDA", "NOT VALID"},
        {"SOMBRA", "SHADOW"}, {"ESPERA", "WAIT"}, {"SOMBRA · grabando", "SHADOW · recording"}, {"SCARAB · grabando", "SCARAB · recording"},
        {"Velocidad (GPS): {} Km/h", "Speed (GPS): {} km/h"},
        {"[ SOMBRA: {} ]  toca para cambiar", "[ SHADOW: {} ]  tap to change"},
        {"Cargando los modelos...", "Loading the models..."},
        // --- opciones
        {"Opciones", "Options"}, {"Reiniciar app", "Restart app"}, {"Cerrar app", "Close app"},
        {"Suelta PrexPilot primero", "Disengage PrexPilot first"}, {"No disponible", "Not available"},
        {"Desinstalar PrexPilot", "Uninstall PrexPilot"}, {"ABRIR", "OPEN"}, {"Pruebas previas", "Preliminary checks"},
        {"Activar PrexPilot (al reabrir)", "Enable PrexPilot (on reopening)"},
        {"BORRAR", "CLEAR"}, {"HECHO", "DONE"}, {"Aprendizaje del volante", "Wheel learning"},
        {"Volante al valor bueno (+0,12°)", "Wheel back to good value (+0.12°)"},
        {"CALIBRAR", "CALIBRATE"}, {"EN MARCHA", "RUNNING"}, {"Calibrar el volante con el GPS", "Calibrate the wheel with GPS"},
        {"Crucero adaptativo", "Adaptive cruise"}, {"1 · Centrado automático", "1 · Automatic centring"},
        {"2 · Foco fijo lluvia (al reabrir)", "2 · Fixed focus, rain (on reopening)"},
        {"3 · Corregir inclinación del móvil", "3 · Correct phone tilt"},
        {"Mirada (foto al soltarse)", "Snapshot (photo when it lets go)"},
        {"Modelo", "Model"}, {"falta", "missing"}, {"reinicia", "restart"}, {"Actual (conduce)", "Current (drives)"},
        {"cambio pendiente: reinicia app", "change pending: restart app"}, {"pendiente: reabre app", "pending: reopen app"},
        {"error al guardar", "could not save"},
        // --- pruebas previas
        {"Capturas sin actuación sobre el coche. Úsalas con el coche estacionado.", "Recordings that never act on the car. Use them while parked."},
        {"El registro CAN normal se mantiene durante el ensayo.", "Normal CAN logging goes on during the test."},
        {"Avanzar automáticamente", "Move on automatically"}, {"Iniciar", "Start"}, {"Continuar", "Continue"}, {"Cancelar", "Cancel"}, {"Volver", "Back"},
        {"Nueva captura", "New recording"}, {"Guardada", "Saved"}, {"En curso", "Running"}, {"Pendiente", "Pending"},
        {"1. Estado del teléfono y opciones · {}", "1. Phone status and options · {}"}, {"2. Panda y señales CAN (30 s) · {}", "2. Panda and CAN signals (30 s) · {}"},
        {"3. Cámara y modelo (10 s) · {}", "3. Camera and model (10 s) · {}"},
        {"Informe en Descargas / prexpilot / pruebas-previas", "Report in Download / prexpilot / pruebas-previas"},
        {"Pulsa Iniciar para recoger los datos previos.", "Press Start to collect the preliminary data."},
        {"Recogiendo datos. No se envían órdenes al coche.", "Collecting data. No commands are sent to the car."},
        {"Prueba {} de 3: recogiendo datos", "Check {} of 3: collecting data"},
        {"Prueba {} guardada. Pulsa Continuar para la siguiente.", "Check {} saved. Press Continue for the next one."},
        {"Datos recogidos. Captura adicional terminada; el registro normal continúa.", "Data collected. Extra recording finished; normal logging goes on."},
        {"Captura cancelada.", "Recording cancelled."}, {"Captura interrumpida", "Recording interrupted"},
        {"No se completó la captura: {}", "The recording was not completed: {}"}, {"No se confirmó el cierre: {}", "Closing was not confirmed: {}"},
        {"No se ha confirmado el cierre de la captura. No continúes el ensayo.", "The recording did not close properly. Do not continue the test."},
        // --- arranque y modo cámara
        {"Recuperación automática. No es necesario tocar la pantalla.", "Automatic recovery. No need to touch the screen."},
        {"Iniciando servicios de PrexPilot…", "Starting PrexPilot services…"},
        {"Arranque automático", "Automatic start"}, {"Abrir PrexPilot en marcha", "Open PrexPilot when driving"},
        {"Se abrirá solo al circular con el móvil cargando", "It will open by itself when driving with the phone charging"}, {"En marcha: abriendo PrexPilot", "Driving: opening PrexPilot"},
        {"Cerrando PrexPilot…", "Closing PrexPilot…"}, {"Preparando modelo…", "Preparing the model…"}, {"Preparando grabación…", "Preparing to record…"}, {"Preparando cámara…", "Preparing the camera…"},
        {"La cámara está reservada para grabar ruta", "The camera is in use to record the drive"}, {"Entrar en modo dashcam", "Enter dashcam mode"},
        {"Suelta PrexPilot antes de pasar a dashcam", "Disengage PrexPilot before switching to dashcam"},
        {"Todavía se está guardando. No se ha abierto el modelo.", "Still saving. The model has not been opened."},
        {"Cámara y ubicación necesarias para grabar la ruta", "Camera and location are needed to record the drive"}, {"Primero finaliza una grabación", "Finish a recording first"},
        {"Finalizar", "Finish"}, {"Finalizado", "Finished"}, {"Grabación de rutas", "Drive recording"},
    };

    private static final Map<String, Integer> EXACTOS = new HashMap<>();
    private static final List<Object[]> PLANTILLAS = new ArrayList<>();
    static {
        for (int i = 0; i < TABLA.length; i++) {
            String es = TABLA[i][0];
            if (!es.contains("{}")) { EXACTOS.put(es, i); continue; }
            StringBuilder p = new StringBuilder();
            String[] trozos = es.split("\\{\\}", -1);
            for (int k = 0; k < trozos.length; k++) { if (k > 0) p.append("(.+?)"); p.append(Pattern.quote(trozos[k])); }
            PLANTILLAS.add(new Object[]{Pattern.compile(p.toString()), i});
        }
    }
    private static final Map<String, String> VISTOS = new HashMap<>();

    /** El texto en el idioma del teléfono. */
    public static String t(String s) {
        if (s == null || s.isEmpty() || "es".equals(ACTUAL)) return s;
        synchronized (VISTOS) {
            String r = VISTOS.get(s);
            if (r == null) {
                if (VISTOS.size() > 400) VISTOS.clear();   // los que llevan números cambian sin parar
                VISTOS.put(s, r = traducir(s, ACTUAL));
            }
            return r;
        }
    }

    static String traducir(String s, String idioma) {
        int col = "en".equals(idioma) ? 1 : 0;
        if (col == 0) return s;
        if (s.indexOf('\n') >= 0) {
            StringBuilder b = new StringBuilder();
            for (String l : s.split("\n", -1)) { if (b.length() > 0) b.append('\n'); b.append(traducir(l, idioma)); }
            return b.toString();
        }
        String limpio = s.trim();
        if (limpio.isEmpty()) return s;
        String r = linea(limpio, idioma, col);
        if (r == null) return s;
        int i = s.indexOf(limpio);
        return s.substring(0, i) + r + s.substring(i + limpio.length());
    }

    private static String linea(String s, String idioma, int col) {
        Integer fila = EXACTOS.get(s);
        if (fila != null) return TABLA[fila][col];
        for (Object[] p : PLANTILLAS) {
            Matcher m = ((Pattern) p[0]).matcher(s);
            if (!m.matches()) continue;
            StringBuilder b = new StringBuilder();
            String[] trozos = TABLA[(Integer) p[1]][col].split("\\{\\}", -1);
            for (int k = 0; k < trozos.length; k++) { if (k > 0) b.append(traducir(m.group(k), idioma)); b.append(trozos[k]); }
            return b.toString();
        }
        return null;
    }
}
