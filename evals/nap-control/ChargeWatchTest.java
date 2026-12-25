import ai.flow.common.ChargeWatch;

/** Aviso de «móvil sin carga». */
public class ChargeWatchTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok  " : "MAL ") + what); if (!ok) System.exit(1); }
    public static void main(String[] a) {
        ChargeWatch w = new ChargeWatch();
        check(!w.update(true, false, false, 0) && !w.activo, "sin carga 0 s: nada");
        check(!w.update(true, false, false, 59_000) && !w.activo, "sin carga 59 s: nada");
        check(w.update(true, false, false, 60_000) && w.activo, "sin carga 60 s: aviso y frase");
        check(!w.update(true, false, false, 120_000) && w.activo, "la frase una sola vez por episodio");
        check(!w.update(true, true, false, 125_000) && w.activo, "carga 5 s: sigue el aviso");
        check(!w.update(true, true, false, 135_000) && !w.activo, "carga 10 s: fin del episodio");
        w.update(true, false, true, 200_000);
        check(!w.update(true, false, true, 260_000) && w.activo, "NAP enganchado: pantalla sí, frase no");
        check(w.update(true, false, false, 265_000), "al soltar NAP, la frase");
        check(!w.update(false, false, false, 270_000) && !w.activo, "sin CAN (sin panda): nada");
        check(!w.update(true, true, false, 0) && !w.activo, "cargando con CAN: nada");
        ChargeWatch b = new ChargeWatch();
        check(b.bateria(11, false, false) == 0, "11 %: nada");
        check(b.bateria(10, false, true) == 0, "10 % con NAP enganchado: espera");
        check(b.bateria(10, false, false) == ChargeWatch.EV_BATERIA, "10 % al soltar: aviso");
        check(b.bateria(9, false, false) == 0, "el aviso del 10 % una vez");
        check(b.bateria(5, false, true) == ChargeWatch.EV_BATERIA_CASI, "5 %: aviso aunque NAP dirija");
        check(b.bateria(3, false, false) == 0, "el del 5 % una vez");
        check(b.bateria(3, true, false) == 0 && b.bateria(9, false, false) == ChargeWatch.EV_BATERIA, "cargar rearma");
        check(b.bateria(8, true, false) == 0 && b.bateria(-1, false, false) == 0, "cargando o sin dato: nada");
        // Números de aviso únicos: el 40 repetido hacía decir «crucero activado» en vez de «no estoy cargando». Se buscan
        // solos todos los EV_ de las clases que los definen, para que uno nuevo no se escape de la prueba.
        Class<?>[] clases = {ChargeWatch.class, ai.flow.common.nap.NapLoop.class, ai.flow.common.nap.NapThermal.class,
                ai.flow.common.nap.NapHands.class, ai.flow.common.nap.NapWake.class};
        java.util.Map<Integer, String> vistos = new java.util.HashMap<>();
        for (Class<?> c : clases)
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                int m = f.getModifiers();
                if (!f.getName().startsWith("EV_") || f.getType() != int.class || !java.lang.reflect.Modifier.isStatic(m)
                        || !java.lang.reflect.Modifier.isFinal(m)) continue;
                try { f.setAccessible(true); } catch (RuntimeException ignored) { }
                int e;
                try { e = f.getInt(null); } catch (IllegalAccessException x) { throw new RuntimeException(x); }
                String antes = vistos.put(e, c.getSimpleName() + "." + f.getName());
                if (antes != null) check(false, "número de aviso repetido: " + e + " (" + antes + " y " + c.getSimpleName() + "." + f.getName() + ")");
            }
        check(vistos.size() >= 25, vistos.size() + " números de aviso distintos (24 avisos + EV_NINGUNO)");
        System.out.println("ChargeWatchTest batería y números OK");
    }
}
