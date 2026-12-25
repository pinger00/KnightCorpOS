package ai.flow.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * El programa de la panda, puesto desde el móvil (versión pública). Sin Android: se prueba entero en el PC.
 *
 * Son las órdenes de la librería de comma (Panda.flash_static), en el mismo orden; con ella se puso la primera panda de este
 * proyecto. Solo escribe la aplicación (sector 1): el arranque, que es lo que permite volver a empezar, no se borra nunca (ni su
 * propio programa lo admite). Nada de DFU ni de recuperación, y ningún reintento automático de una escritura.
 *
 * Antes de escribir exige: una sola panda, Red Panda, fuera del coche, que lleve una de las dos imágenes conocidas (así
 * siempre hay vuelta atrás) y que la nueva esté entera. Una panda a medias se puede terminar siempre.
 * */
public final class PandaPrograma {
    /** Lo que ha salido mal, con la clave del texto que verá el dueño. */
    public static final class Para extends Exception {
        public final String clave;
        public Para(String clave) { super("#" + clave); this.clave = clave; }
    }

    public enum Imagen {
        NAP("DEV-282fae70-DEBUG", "5a108c8d836001a5a77e255d0b8980a868d93735d18bab53f336ed5073f648fc", 83816, 18, 59),
        COMMA("DEV-2b70e283-DEBUG", "0a2cd18abe699daeb6c4abe0611bffbd7acb7a56f5b75e8ed0e19dfac3ab6b2c", 64804, 16, 58);
        final String version, sha; final int bytes, salud, largoSalud;
        Imagen(String v, String s, int b, int h, int l) { version = v; sha = s; bytes = b; salud = h; largoSalud = l; }

        public void comprueba(byte[] b) throws Para {
            try {
                StringBuilder h = new StringBuilder();
                for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) h.append(String.format("%02x", x));
                if (b.length != bytes || !h.toString().equals(sha) || !new String(b, StandardCharsets.ISO_8859_1).contains(version)) throw new Para("pp_imagen");
            } catch (java.security.NoSuchAlgorithmException e) { throw new Para("pp_imagen"); }
        }
    }

    /** Una panda abierta. */
    public interface Usb {
        String serie();
        boolean arranque();
        /** El modelo según su ficha USB (byte alto de bcdDevice). */
        int modeloUsb();
        /** Control 0xC0; menos bytes de los pedidos es lo que haya contestado. */
        byte[] lee(int peticion, int valor, int largo) throws Exception;
        /** Control 0xC0 sin datos, como la librería. */
        void orden(int peticion, int valor) throws Exception;
        /** Extremo 2; o se envía entero o falla. */
        void bulto(byte[] datos) throws Exception;
        void cierra();
    }

    public interface Mesa {
        /** La única panda conectada, o Para (pp_ninguna, pp_varias, pp_permiso). */
        Usb abre() throws Exception;
        /** Espera a que ESTA panda vuelva en ese modo; null si no vuelve a tiempo. */
        Usb espera(String serie, boolean arranque, int segundos) throws Exception;
        /** ¿Está ahora a la vista, y esperando un programa? */
        boolean enArranque();
    }

    public interface Aviso { void di(String s); }

    static final int SECTOR = 0x20000, TROZO = 0x200, INICIO = 0x8020000;
    private final byte[] nap, comma; private final Mesa mesa; private final Aviso log;

    public PandaPrograma(byte[] nap, byte[] comma, Mesa mesa, Aviso log) throws Para {
        Imagen.NAP.comprueba(nap); Imagen.COMMA.comprueba(comma);
        this.nap = nap; this.comma = comma; this.mesa = mesa; this.log = log;
    }

    private byte[] datos(Imagen i) { return i == Imagen.NAP ? nap : comma; }

    /** Qué lleva y cómo está. Solo lecturas. */
    public static final class Estado {
        public String serie;
        /** "NAP", "COMMA", "OTRA" o "ARRANQUE" (espera un programa). */
        public String lleva;
        public boolean enCoche, sana;
    }

    private static byte[] exacto(Usb u, int peticion, int largo) throws Exception {
        byte[] b = u.lee(peticion, 0, largo);
        if (b.length != largo) throw new java.io.IOException("la panda contesta a medias a 0x" + Integer.toHexString(peticion));
        return b;
    }

    private static int u32(byte[] b, int i) { return b[i] & 255 | (b[i + 1] & 255) << 8 | (b[i + 2] & 255) << 16 | (b[i + 3] & 255) << 24; }

    private Estado mira(Usb u) throws Exception {
        Estado e = new Estado(); e.serie = u.serie();
        byte[] tipo = u.lee(0xC1, 0, 0x40);
        // Un arranque antiguo no conoce la 0xC1 y devuelve su eco: entonces vale la ficha USB.
        boolean eco = u.arranque() && tipo.length == 0xC && tipo[2] == (byte) 0xC1 && tipo[3] == 0x3E;
        if (tipo.length < 1 || (eco ? u.modeloUsb() : tipo[0]) != 7) throw new Para("pp_tipo");
        if (u.arranque()) {
            // El arranque de fábrica solo acepta programas firmados por comma: con estos se quedaría sin ninguno. Se ve antes de borrar.
            if (new String(u.lee(0xD6, 0, 0x40), StandardCharsets.ISO_8859_1).contains("RELEASE")) throw new Para("pp_fabrica");
            e.lleva = "ARRANQUE"; return e;
        }
        byte[] firma = Arrays.copyOf(exacto(u, 0xD3, 0x40), 0x80); System.arraycopy(exacto(u, 0xD4, 0x40), 0, firma, 0x40, 0x40);
        Imagen im = null;
        for (Imagen i : Imagen.values()) { byte[] d = datos(i); if (Arrays.equals(firma, Arrays.copyOfRange(d, d.length - 0x80, d.length))) im = i; }
        if (im == null) { e.lleva = "OTRA"; return e; }
        e.lleva = im.name();
        byte[] v = exacto(u, 0xDD, 3);
        if ((v[0] & 255) != im.salud || v[1] != 4) return e;              // no contesta como esa imagen: no está sana
        byte[] s = exacto(u, 0xD2, im.largoSalud);
        e.enCoche = u32(s, 4) > 6500 || u32(s, 4) < 0 || s[32] != 0 || s[33] != 0;
        // En silencio y sin permiso para mandar. Los fallos, solo en la de NAP: es la que irá al coche.
        e.sana = s[34] == 0 && s[36] == 0 && (im != Imagen.NAP || u32(s, 28) == 0);
        return e;
    }

    public Estado mirar() throws Exception {
        Usb u = mesa.abre();
        try { Estado e = mira(u); log.di("Panda: " + e.lleva + (e.enCoche ? ", en el coche" : "") + (e.sana ? ", bien" : "")); return e; } finally { u.cierra(); }
    }

    /** Lo que hace Panda.flash_static con el H7. */
    static void escribe(Usb u, byte[] b) throws Exception {
        byte[] eco = u.lee(0xB0, 0, 0xC);
        if (eco.length < 8 || eco[4] != (byte) 0xDE || eco[5] != (byte) 0xAD || eco[6] != (byte) 0xD0 || eco[7] != 0x0D) throw new Para("pp_arranque");
        int ultimo = b.length / SECTOR + 1;
        if (ultimo < 1 || ultimo >= 7) throw new Para("pp_imagen");
        u.orden(0xB1, 0);
        for (int i = 1; i <= ultimo; i++) u.orden(0xB2, i);
        for (int i = 0; i < b.length; i += TROZO) u.bulto(Arrays.copyOfRange(b, i, Math.min(b.length, i + TROZO)));
    }

    /**
     * Pone el programa. Comprueba todo antes; desde que la panda se reinicia para escribir, cualquier fallo la deja esperando un
     * programa, y basta con volver a llamar aquí. Solo termina bien si la panda ha vuelto y contesta como debe.
     */
    public Estado poner(Imagen cual) throws Exception {
        byte[] b = datos(cual); cual.comprueba(b);
        Usb u = mesa.abre(); String serie;
        try {
            Estado e = mira(u); serie = e.serie;
            if (serie == null || !serie.matches("[0-9a-f]{24}")) throw new Para("pp_arranque");
            if (e.lleva.equals("OTRA")) throw new Para("pp_otra");
            if (e.enCoche) throw new Para("pp_en_coche");
            if (e.lleva.equals(cual.name())) { if (!e.sana) throw new Para("pp_mal"); return e; }
            if (!u.arranque()) {
                log.di("La panda se prepara para recibir el programa.");
                try { u.orden(0xD1, 1); } catch (Exception x) { log.di("(se reinicia sin contestar)"); }
                u.cierra(); u = null;
                u = mesa.espera(serie, true, 20);
                if (u == null) throw new Para("pp_no_entra");
                mira(u);
            }
            log.di("Escribiendo " + cual.version + " (" + b.length + " bytes).");
            try { escribe(u, b); } catch (Para x) { throw x; } catch (Exception x) { log.di(String.valueOf(x)); throw new Para("pp_corte"); }
            // Cuánto ha escrito, según ella. Solo para el registro: quien decide es su arranque, que comprueba la firma.
            try { byte[] eco = u.lee(0xB0, 0, 0xC); log.di("Ha escrito " + (u32(eco, 8) - INICIO) + " de " + b.length + " bytes."); } catch (Exception x) { log.di("(no dice cuánto ha escrito)"); }
            try { u.orden(0xD8, 0); } catch (Exception x) { log.di("(se reinicia sin contestar)"); }
        } finally { if (u != null) u.cierra(); }
        log.di("Escrito. Esperando a que arranque.");
        u = mesa.espera(serie, false, 30);
        if (u == null) throw new Para(mesa.enArranque() ? "pp_se_queda" : "pp_no_vuelve");
        try {
            Estado e = mira(u);
            if (!e.lleva.equals(cual.name()) || !e.sana) throw new Para("pp_mal");
            log.di("Comprobada: lleva " + cual.version + ", en silencio.");
            return e;
        } finally { u.cierra(); }
    }
}
