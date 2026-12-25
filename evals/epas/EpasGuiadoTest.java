package ai.flow.common;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** El modo guiado: coche correcto, orden de los pasos y ensayo. Coches inventados; nada real. a[0] = firmware, a[1] = cargador. */
public final class EpasGuiadoTest {
    interface T { void run() throws Exception; }
    static int n;
    static void para(T t, String texto) throws Exception {
        try { t.run(); } catch (EpasGuard.Stop e) {
            if (!e.getMessage().contains(texto)) throw new AssertionError("esperaba «" + texto + "», salió: " + e.getMessage());
            n++; System.out.println("ok  " + e.getMessage()); return;
        }
        throw new AssertionError("no paró: " + texto);
    }
    static void vale(boolean b, String q) { if (!b) throw new AssertionError(q); n++; System.out.println("ok  " + q); }

    /** Pone la cifra de control que toca. */
    static String vin(String v) throws Exception {
        for (char c : "0123456789X".toCharArray()) {
            String x = v.substring(0, 8) + c + v.substring(9);
            try { EpasCoche.comprobar(x); return x; } catch (EpasGuard.Stop e) { if (!e.getMessage().contains("cifra de control")) return x; }
        }
        throw new AssertionError(v);
    }
    static byte[] trozo(String v, int k) {
        byte[] d = new byte[8]; d[0] = (byte) k;
        byte[] t = (v + "AA00").getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(t, k * 7, d, 1, 7);
        return d;
    }
    static EpasCoche coche(String v) throws Exception { EpasCoche c = new EpasCoche(); for (int k = 0; k < 3; k++) c.trama(0, 0x718, trozo(v, k)); return c; }

    /** Panda de mentira con reloj propio: el coche habla 10 veces por segundo y un trozo del bastidor por minuto. */
    static class Panda implements EpasPanda.Usb {
        double t; final String v; double calla = 1e9, vuelve = 1e9; int bus = 0; boolean rota; final List<Integer> pedido = new ArrayList<>(); int envios;
        Panda(String v) { this.v = v; }
        public void controlWrite(int r, int a, int b, byte[] d) { if (a != 0 || b != 0) throw new AssertionError("valor"); pedido.add(r); }
        public byte[] controlRead(int r, int a, int b, int n) { throw new AssertionError("lectura"); }
        public int bulkWrite(int e, byte[] d, int ms) { envios++; return d.length; }
        public byte[] bulkRead(int e, int n, int ms) {
            double antes = t; t += .1;
            if (t > calla && t < vuelve) return null;
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] x = EpasPanda.pack(new long[]{0x370}, new byte[][]{new byte[8]}, new int[]{bus}, false).get(0);
            o.write(x, 0, x.length);
            if ((int) ((antes + 40) / 60) != (int) ((t + 40) / 60)) { byte[] y = EpasPanda.pack(new long[]{0x718}, new byte[][]{trozo(v, (int) ((t + 40) / 60) % 3)}, new int[]{0}, false).get(0); o.write(y, 0, y.length); }
            byte[] r = o.toByteArray(); if (rota) r[7] ^= 1; return r;
        }
    }

    public static void main(String[] a) throws Exception {
        String s1 = vin("5YJSA6H1_DFP00001"), s2 = vin("5YJSA6H1_DFP00002");
        // --- el coche correcto
        vale(coche(s1).ano() == 2013 && coche(s1).huella().length() == 64, "Model S de 2013 reconocido");
        vale(!coche(s1).huella().equals(coche(s2).huella()), "dos coches, dos huellas");
        para(() -> coche(s1.substring(0, 16) + "9").ano(), "cifra de control");
        para(() -> coche(vin("5YJXA6H1_DFP00001")).ano(), "no es un Model S");
        para(() -> coche(vin("5YJSA6H1_GFP00001")).ano(), "2012 a 2014");
        para(() -> coche("5YJSA6H1\0DFP00001").ano(), "no se entiende");
        para(() -> { EpasCoche c = coche(s1); c.trama(0, 0x718, trozo(s2, 2)); }, "dos bastidores");
        EpasCoche otro = new EpasCoche(); for (int k = 0; k < 3; k++) otro.trama(1, 0x718, trozo(s1, k));
        vale(!otro.completo(), "el bastidor solo cuenta por el bus del coche");
        // --- escuchar
        Panda p = new Panda(s1);
        EpasCoche c = EpasCoche.escuchar(p, () -> p.t, EpasCoche.ESPERA_S, x -> { });
        vale(c != null && c.huella().equals(coche(s1).huella()), String.format("escuchando se sabe qué coche es en %.0f s", p.t));
        vale(p.envios == 0 && new java.util.HashSet<>(p.pedido).equals(new java.util.HashSet<>(java.util.Arrays.asList(0xe7, 0xc0, 0xf3))), "escuchando no se manda nada al coche");
        Panda q = new Panda(s1); q.calla = 50; q.vuelve = 64;
        para(() -> EpasCoche.escuchar(q, () -> q.t, EpasCoche.ESPERA_S, x -> { }), "callado más de");
        Panda r = new Panda(s1); r.rota = true;
        para(() -> EpasCoche.escuchar(r, () -> r.t, EpasCoche.ESPERA_S, x -> { }), "datos rotos");
        Panda u = new Panda(s1); u.bus = 1; Panda corto = new Panda(s1);
        vale(EpasCoche.escuchar(corto, () -> corto.t, 90, x -> { }) == null, "si no llega a tiempo, no se inventa el coche");
        // --- el orden
        File d = Files.createTempDirectory("epas-pasos-").toFile(), rec = new File(d, "recibo");
        EpasPasos e = new EpasPasos(d, rec);
        String A = coche(s1).huella(), B = coche(s2).huella(), P = "0123456789abcdef01234567", Q = "aaaaaaaaaaaaaaaaaaaaaaaa", S = "5".repeat(64);
        para(e::panda, "ninguna panda registrada");
        vale(e.siguiente().equals("ORDENADOR"), "empieza en el ordenador");
        Files.write(rec.toPath(), ("panda=" + P + "\n").getBytes());
        vale(e.panda().equals(P), "panda del dueño");
        para(e::apto, "visto bueno");
        Files.write(rec.toPath(), ("panda=" + P + "\ncoche=bien\n").getBytes());
        vale(e.siguiente().equals("COMPROBAR"), "siguiente: COMPROBAR");
        para(() -> e.puedeLeer(A, P), "primero COMPROBAR");
        para(() -> e.puedeParchear(A, P, S), "primero COMPROBAR");
        e.comprobado(A, P); e.puedeLeer(A, P);
        para(() -> e.puedeLeer(B, P), "no es el coche");
        para(() -> e.puedeLeer(A, Q), "no es la panda");
        para(() -> e.puedeParchear(A, P, S), "primero LEER");
        e.leyendo(); e.leido(S);
        vale(e.siguiente().equals("ENSAYO"), "siguiente: ENSAYO");
        para(() -> e.puedeParchear(A, P, S), "falta el ENSAYO");
        e.ensayado(S);
        vale(e.siguiente().equals("COPIA"), "siguiente: copia en el ordenador");
        para(() -> e.puedeParchear(A, P, S), "guardar la copia");
        Files.write(rec.toPath(), ("panda=" + P + "\ncoche=bien\ncopia=" + "6".repeat(64) + "\n").getBytes());
        para(() -> e.puedeParchear(A, P, S), "guardar la copia");
        Files.write(rec.toPath(), ("panda=" + P + "\ncoche=bien\ncopia=" + S + "\n").getBytes());
        e.puedeParchear(A, P, S);
        vale(e.siguiente().equals("PARCHEAR"), "todo hecho: PARCHEAR");
        para(() -> e.puedeParchear(B, P, S), "no es el coche");
        para(() -> e.puedeParchear(A, Q, S), "no es la panda");
        para(() -> e.puedeParchear(A, P, "7".repeat(64)), "no es la que se leyó hoy");
        e.comprobado(A, P); e.puedeParchear(A, P, S); vale(true, "repetir COMPROBAR no borra lo hecho hoy");
        File g = new File(d, "guiado.properties"); byte[] bueno = Files.readAllBytes(g.toPath());
        Files.write(g.toPath(), new String(bueno).replace(EpasGuard.today(), "2026-01-01").getBytes());
        para(() -> e.puedeParchear(A, P, S), "primero COMPROBAR");
        vale(e.siguiente().equals("COMPROBAR"), "al día siguiente se empieza de cero");
        Files.write(g.toPath(), bueno); e.leyendo();
        para(() -> e.puedeParchear(A, P, S), "primero LEER");
        e.comprobado(B, P); para(() -> e.puedeLeer(A, P), "no es el coche"); vale(e.siguiente().equals("LEER"), "otro coche: se empieza de cero");
        // --- la salida de emergencia
        para(() -> e.puedeRestaurar(A), "no se restaura en otro coche");
        para(() -> e.puedeRestaurar(null), "no consta");
        e.escribiendo(A); g.delete(); rec.delete();
        vale(e.puedeRestaurar(A).contains("este teléfono"), "tras empezar a escribir se puede RESTAURAR otro día y sin ordenador");
        vale(e.puedeRestaurar(null).startsWith("AVISO"), "y aunque el coche ya no diga su bastidor");
        para(() -> e.puedeRestaurar(B), "no se restaura en otro coche");
        // --- después de escribir, el asistente solo ofrece lo que toca
        Files.write(rec.toPath(), ("panda=" + P + "\ncoche=bien\n").getBytes());
        vale(e.siguiente().equals("RECUPERAR"), "escritura sin acabar: solo RESTAURAR");
        e.comprobado(A, P); para(() -> e.puedeParchear(A, P, S), "solo cabe RESTAURAR");
        e.acabado("duda"); vale(e.siguiente().equals("TALLER"), "sin confirmar: que la vea un taller");
        e.acabado("bien"); vale(e.siguiente().equals("REVISAR"), "parcheada: comprobarla en parado");
        e.revisado(); vale(e.siguiente().equals("ARMAR"), "revisada: primer uso");
        e.escribiendo(null); vale(e.siguiente().equals("RECUPERAR") && e.puedeRestaurar(A) != null, "RESTAURAR sin bastidor conserva el coche");
        e.intacta(); vale(e.siguiente().equals("REVISAR"), "si no llegó a escribir, sigue como estaba (y se revisa otra vez)");
        e.escribiendo(A); e.acabado("original"); vale(!e.siguiente().matches("RECUPERAR|TALLER|REVISAR|ARMAR"), "restaurada: vuelve al recorrido normal");
        // --- un fallo antes de escribir deja las cosas como estaban, también si ya venía a medias
        String nada = "FALLÓ ANTES DE ESCRIBIR", medias = "FALLÓ LA ESCRITURA";
        e.escribiendo(A); vale(e.fallo(true).startsWith(medias), "corte escribiendo: manda RESTAURAR");
        for (int k = 0; k < 3; k++) { e.escribiendo(A); e.intacta(); vale(e.siguiente().equals("RECUPERAR") && e.fallo(false).startsWith(medias), "RESTAURAR que falla pronto tras un corte: sigue pidiendo recuperarla"); }
        e.acabado("bien"); e.escribiendo(A); e.intacta(); vale(e.siguiente().equals("REVISAR") && e.fallo(false).startsWith(nada), "RESTAURAR que falla pronto con la EPAS bien: no alarma");
        e.acabado("original"); e.escribiendo(A); e.intacta(); vale(e.fallo(false).startsWith(nada) && !e.fallo(false).contains("RESTAURAR"), "PARCHEAR que falla antes de escribir: no manda RESTAURAR");
        vale(e.fallo(true).startsWith(medias), "lo que diga el grabador manda sobre lo apuntado");
        // --- volver al original quita antes el permiso para mover el volante
        File permiso = new File(d, "nap-conducir"); Files.write(permiso.toPath(), new byte[]{1});
        vale(e.desarmar(permiso).startsWith("OK") && !permiso.exists(), "antes de volver al original se desarma");
        vale(e.desarmar(permiso).startsWith("OK"), "y si no estaba armado, no estorba");
        File fijo = new File(d, "no-se-borra"); fijo.mkdir(); Files.write(new File(fijo, "x").toPath(), new byte[]{1});
        e.acabado("bien"); e.revisado(); para(() -> e.desarmar(fijo), "no se ha escrito nada");
        e.escribiendo(A); vale(e.desarmar(fijo).startsWith("AVISO"), "con la EPAS a medias, recuperarla va primero"); e.acabado("original");
        // --- el ensayo
        byte[] fw = Files.readAllBytes(new File(a[0]).toPath()); File boot = new File(a[1]);
        long t0 = System.nanoTime(); File w = new File(d, "ensayo");
        EpasEnsayo.hacer(fw, boot, w, System.out::println);
        vale(!w.exists(), String.format("ensayo completo en %.1f s y sin dejar restos", (System.nanoTime() - t0) / 1e9));
        byte[] malo = fw.clone(); malo[0x20000] ^= 1;
        para(() -> EpasEnsayo.hacer(malo, boot, w, x -> { }), "versión compatible");
        File bb = new File(d, "cargador"); byte[] z = Files.readAllBytes(boot.toPath()); z[9] ^= 1; Files.write(bb.toPath(), z);
        para(() -> EpasEnsayo.hacer(fw, bb, w, x -> { }), "no terminó");
        System.out.println("TODO OK (" + n + ")");
    }
}
