package ai.flow.common;

import java.io.File;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * El orden obligatorio del parche (versión pública): cada paso abre el siguiente y todos valen solo para el mismo día,
 * el mismo coche y la misma panda. Si algo cambia, se empieza de cero. No habla con la panda ni con el coche.
 *
 *   recibo del ordenador → COMPROBAR → LEER → ENSAYO → copia en el ordenador → PARCHEAR
 * */
public final class EpasPasos {
    /** Lo escribe «Conocer mi coche» en el ordenador: panda registrada, coche apto y qué copia tiene guardada. */
    public static final File RECIBO = new File(System.getProperty("prex.epas.recibo", "/sdcard/flowpilot/epas-recibo"));
    private final File guiado, escrito, recibo;

    public EpasPasos(File dir, File recibo) {
        guiado = new File(dir, "guiado.properties"); escrito = new File(dir, "escrito.properties"); this.recibo = recibo;
    }

    static Properties lee(File f) {
        Properties p = new Properties();
        if (f.isFile()) try (InputStream i = Files.newInputStream(f.toPath())) { p.load(i); } catch (Exception e) { return new Properties(); }
        return p;
    }

    private static void guarda(File f, Properties p) throws Exception {
        File t = new File(f.getPath() + ".nuevo");
        try (Writer w = Files.newBufferedWriter(t.toPath(), StandardCharsets.UTF_8)) { p.store(w, null); }
        Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** El número de la panda de este dueño, o Stop. */
    public String panda() throws EpasGuard.Stop {
        String s = lee(recibo).getProperty("panda", "");
        if (!s.matches("[0-9a-f]{24}")) throw new EpasGuard.Stop("no hay ninguna panda registrada: hazlo en «Conocer mi coche», en el ordenador");
        return s;
    }

    /** «Conocer mi coche» ha visto el coche, un viaje escuchando y PrexPilot calculando sin mandar. */
    public void apto() throws EpasGuard.Stop {
        if (!"bien".equals(lee(recibo).getProperty("coche"))) throw new EpasGuard.Stop("«Conocer mi coche» todavía no ha dado el visto bueno a este coche");
    }

    private Properties deHoy() {
        Properties p = lee(guiado);
        return EpasGuard.today().equals(p.getProperty("dia")) ? p : new Properties();
    }

    private Properties exige(String huella, String panda) throws EpasGuard.Stop {
        Properties p = deHoy();
        if (p.isEmpty()) throw new EpasGuard.Stop("primero COMPROBAR (vale solo para hoy)");
        if (!huella.equals(p.getProperty("coche"))) throw new EpasGuard.Stop("este no es el coche que se comprobó: empieza de nuevo por COMPROBAR");
        if (!panda.equals(p.getProperty("panda"))) throw new EpasGuard.Stop("esta no es la panda que se comprobó: empieza de nuevo por COMPROBAR");
        return p;
    }

    /** COMPROBAR ha salido bien. Repetirlo con el mismo coche y la misma panda no borra lo hecho hoy. */
    public void comprobado(String huella, String panda) throws Exception {
        Properties p = deHoy();
        if (!huella.equals(p.getProperty("coche")) || !panda.equals(p.getProperty("panda"))) p = new Properties();
        p.setProperty("dia", EpasGuard.today()); p.setProperty("coche", huella); p.setProperty("panda", panda);
        guarda(guiado, p);
    }

    public void puedeLeer(String huella, String panda) throws EpasGuard.Stop { apto(); exige(huella, panda); }

    /** Antes de leer: la lectura anterior y su ensayo dejan de valer. */
    public void leyendo() throws Exception { Properties p = deHoy(); p.remove("lectura"); p.remove("ensayo"); guarda(guiado, p); }

    public void leido(String sha) throws Exception { Properties p = deHoy(); p.setProperty("lectura", sha); guarda(guiado, p); }

    /** La lectura de hoy, que es lo que se ensaya. */
    public String lectura() throws EpasGuard.Stop {
        String s = deHoy().getProperty("lectura");
        if (s == null) throw new EpasGuard.Stop("primero LEER hoy la EPAS de este coche");
        return s;
    }

    public void ensayado(String sha) throws Exception { Properties p = deHoy(); p.setProperty("ensayo", sha); guarda(guiado, p); }

    /** Todo hecho hoy, con este coche y esta panda, y la copia fuera del teléfono. */
    public void puedeParchear(String huella, String panda, String shaActual) throws EpasGuard.Stop {
        String w = lee(escrito).getProperty("estado", "nada");
        if (w.equals("escribiendo") || w.equals("duda")) throw new EpasGuard.Stop("la última escritura no acabó bien: aquí solo cabe RESTAURAR o que la vea un taller");
        apto(); Properties p = exige(huella, panda); String l = lectura();
        if (!l.equals(shaActual)) throw new EpasGuard.Stop("la copia del teléfono no es la que se leyó hoy");
        if (!l.equals(p.getProperty("ensayo"))) throw new EpasGuard.Stop("falta el ENSAYO con la lectura de hoy");
        if (!l.equals(lee(recibo).getProperty("copia"))) throw new EpasGuard.Stop("falta guardar la copia en el ordenador («Conocer mi coche», paso 4)");
    }

    /**
     * Se apunta ANTES de escribir: si algo se corta, este coche sigue pudiendo RESTAURAR otro día y el asistente no ofrece
     * otra cosa. huella null (el coche no dice su bastidor): se conserva la que había.
     */
    public void escribiendo(String huella) throws Exception {
        Properties p = lee(escrito);
        if (huella != null) p.setProperty("coche", huella);
        p.setProperty("antes", p.getProperty("estado", "nada")); p.setProperty("estado", "escribiendo"); p.remove("revisado");
        guarda(escrito, p);
    }

    /** Cómo ha acabado: "bien" (parcheada), "original" (restaurada) o "duda" (que la vea alguien antes de escribir más). */
    public void acabado(String estado) throws Exception { Properties p = lee(escrito); p.setProperty("estado", estado); guarda(escrito, p); }

    /** Falló antes de escribir nada: la EPAS sigue como estaba. */
    public void intacta() throws Exception { acabado(lee(escrito).getProperty("antes", "nada")); }

    /** Una escritura que no acabó bien, ya apuntada. escribio: el grabador dice que pudo llegar algo a la EPAS. */
    public String fallo(boolean escribio) {
        if (escribio || siguiente().equals("RECUPERAR")) return "FALLÓ LA ESCRITURA. No apagues el coche ni desconectes nada; avisa (recuperación: RESTAURAR con la copia de hoy).";
        return "FALLÓ ANTES DE ESCRIBIR. En este intento no se ha escrito nada en la EPAS: sigue como estaba.";
    }

    /** El dueño ha comprobado, parado y conduciendo él, que la dirección va como siempre. */
    public void revisado() throws Exception { Properties p = lee(escrito); p.setProperty("revisado", "si"); guarda(escrito, p); }

    /**
     * RESTAURAR es la salida de emergencia: no pide ensayo ni ordenador, pero nunca en un coche distinto. huella null =
     * el coche no dio su bastidor: solo se admite si en este teléfono consta una escritura empezada.
     */
    public String puedeRestaurar(String huella) throws EpasGuard.Stop {
        String e = lee(escrito).getProperty("coche"); Properties p = deHoy();
        if (huella == null) {
            if (e == null) throw new EpasGuard.Stop("el coche no dice su bastidor y aquí no consta que se haya escrito nunca en su EPAS");
            return "AVISO  el coche no dice su bastidor; se sigue porque desde este teléfono se empezó a escribir su EPAS";
        }
        if (huella.equals(e)) return "es el coche cuya EPAS se escribió desde este teléfono";
        if (e == null && huella.equals(p.getProperty("coche")) && p.getProperty("lectura") != null) return "es el coche leído hoy y su EPAS es la compatible";
        throw new EpasGuard.Stop("la EPAS de este coche no se ha escrito desde este teléfono: no se restaura en otro coche");
    }

    /**
     * Antes de volver al original se quita el permiso para mover el volante: si el final queda en duda, que no siga puesto.
     * Si no se puede quitar, no se empieza; salvo con la EPAS a medias, que recuperarla va primero.
     */
    public String desarmar(File permiso) throws EpasGuard.Stop {
        if (!permiso.exists() || permiso.delete() || !permiso.exists()) return "OK  desarmado antes de escribir: NAP ya no puede mover el volante";
        if (siguiente().equals("RECUPERAR")) return "AVISO  no se pudo borrar " + permiso + ": bórralo a mano. Se sigue porque la EPAS está a medias";
        throw new EpasGuard.Stop("no se pudo quitar el permiso para mover el volante (" + permiso + "): no se ha escrito nada");
    }

    /** El siguiente paso, para la pantalla. */
    public String siguiente() {
        Properties w = lee(escrito);
        switch (w.getProperty("estado", "nada")) {
            case "escribiendo": return "RECUPERAR";
            case "duda": return "TALLER";
            case "bien": return "si".equals(w.getProperty("revisado")) ? "ARMAR" : "REVISAR";
            default:
        }
        try { panda(); apto(); } catch (EpasGuard.Stop e) { return "ORDENADOR"; }
        Properties p = deHoy();
        String l = p.getProperty("lectura");
        if (p.isEmpty()) return "COMPROBAR";
        if (l == null) return "LEER";
        if (!l.equals(p.getProperty("ensayo"))) return "ENSAYO";
        if (!l.equals(lee(recibo).getProperty("copia"))) return "COPIA";
        return "PARCHEAR";
    }
}
