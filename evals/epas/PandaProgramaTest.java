package ai.flow.common;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** El grabador de la panda contra una panda simulada que se porta como su arranque real (panda/board/flasher.h y llflash.h):
 *  escribir sin borrar estropea, el puntero solo vuelve al principio al desbloquear, y no arranca nada con la firma mal. */
public class PandaProgramaTest {
    static int n; static byte[] NAP, COMMA; static final String S = "0123456789abcdef01234567";
    static void vale(boolean b, String que) { if (!b) throw new AssertionError(que); n++; }

    static class Panda implements PandaPrograma.Mesa {
        byte[] flash = new byte[0x100000]; boolean arranque, abierto, unlocked, softloader; int puntero, ordenes, corte = -1, tipo = 7, cuantas = 1, modo, fallos, mv = 5236, contacto, saludFalsa; boolean antes, antiguo; boolean noVuelve, noEntra, ocultaVuelta;
        List<String> visto = new ArrayList<>(); int borrados;
        Panda(byte[] app) { Arrays.fill(flash, (byte) -1); System.arraycopy(app, 0, flash, 0x20000, app.length); arranca(); }
        byte[] app() { for (byte[] i : new byte[][]{NAP, COMMA, OTRA}) if (Arrays.equals(i, Arrays.copyOfRange(flash, 0x20000, 0x20000 + i.length))) return i; return null; }
        void arranca() { arranque = softloader || app() == null; softloader = false; unlocked = false; puntero = 0; }
        void enchufa() { arranca(); }
        public PandaPrograma.Usb abre() throws Exception { if (cuantas == 0) throw new PandaPrograma.Para("pp_ninguna"); if (cuantas > 1) throw new PandaPrograma.Para("pp_varias"); return new U(this); }
        public PandaPrograma.Usb espera(String serie, boolean a, int seg) throws Exception { vale(serie.equals(S), "espera a la misma panda"); if (a ? noEntra : noVuelve || ocultaVuelta) return null; return a == arranque ? new U(this) : null; }
        public boolean enArranque() { return arranque && !noVuelve; }
    }
    static byte[] OTRA = new byte[40000];

    static class U implements PandaPrograma.Usb {
        final Panda p; boolean cerrada; final boolean era;
        U(Panda p) { this.p = p; era = p.arranque; vale(!p.abierto, "nunca dos a la vez"); p.abierto = true; }
        public String serie() { return S; } public boolean arranque() { return era; } public int modeloUsb() { return p.tipo; }
        public void cierra() { if (!cerrada) p.abierto = false; cerrada = true; }
        /** corte: se cae el cable justo antes (la orden no llega) o justo después (llega y no hay respuesta). */
        void tic(Runnable hace) throws Exception {
            vale(!cerrada && era == p.arranque, "no se usa una conexión muerta"); boolean c = ++p.ordenes == p.corte;
            if (c && p.antes) throw new java.io.IOException("corte"); hace.run(); if (c) throw new java.io.IOException("corte");
        }
        public byte[] lee(int q, int v, int largo) throws Exception {
            byte[][] r = {new byte[0]};
            tic(() -> { p.visto.add("c " + q + " " + v + " " + largo);
                byte[] a = p.arranque ? null : p.app(); int salud = a == NAP ? 18 : 16;
                if (q == 0xC1) r[0] = p.arranque && p.antiguo ? new byte[]{-1, 0, (byte) 0xC1, 0x3E, (byte) 0xDE, (byte) 0xAD, (byte) 0xD0, 0x0D, 0, 0, 0, 0} : new byte[]{(byte) p.tipo};
                else if (q == 0xD6 && p.arranque) r[0] = "DEV-282fae70-DEBUG".getBytes();
                else if (q == 0xB0 && p.arranque) { byte[] x = new byte[12]; x[4] = (byte) 0xDE; x[5] = (byte) 0xAD; x[6] = (byte) 0xD0; x[7] = 0x0D; for (int i = 0; i < 4; i++) x[8 + i] = (byte) (p.puntero >> 8 * i); r[0] = x; }
                else if (a != null && (q == 0xD3 || q == 0xD4)) r[0] = Arrays.copyOfRange(a, a.length - (q == 0xD3 ? 128 : 64), a.length - (q == 0xD3 ? 64 : 0));
                else if (a != null && q == 0xDD) r[0] = new byte[]{(byte) (p.saludFalsa != 0 ? p.saludFalsa : salud), 4, 5};
                else if (a != null && q == 0xD2) { byte[] s = new byte[salud == 18 ? 59 : 58]; for (int i = 0; i < 4; i++) { s[4 + i] = (byte) (p.mv >> 8 * i); s[28 + i] = (byte) (p.fallos >> 8 * i); } s[32] = (byte) p.contacto; s[36] = (byte) p.modo; r[0] = s; }
                else throw new AssertionError("lectura rara " + q); });
            return Arrays.copyOf(r[0], Math.min(largo, r[0].length));
        }
        public void orden(int q, int v) throws Exception {
            tic(() -> { p.visto.add("c " + q + " " + v + " 0");
                if (q == 0xD1) { vale(v == 1 && !p.arranque, "solo el modo de escritura, nunca DFU"); p.softloader = true; p.arranca(); }
                else if (q == 0xD8) { vale(p.arranque, "reinicio desde el arranque"); p.arranca(); }
                else if (q == 0xB1) { p.unlocked = true; p.puntero = 0x8020000; }
                else if (q == 0xB2) { vale(p.arranque && p.unlocked && v == 1, "solo se borra la aplicación"); Arrays.fill(p.flash, v * 0x20000, (v + 1) * 0x20000, (byte) -1); p.borrados++; }
                else throw new AssertionError("orden rara " + q); });
            if (q == 0xD1 || q == 0xD8) throw new java.io.IOException("se reinicia");
        }
        public void bulto(byte[] d) throws Exception {
            tic(() -> { p.visto.add("b " + d.length + " " + Arrays.hashCode(d)); vale(p.arranque && p.unlocked && d.length % 4 == 0, "se escribe desbloqueada");
                for (byte x : d) { int i = p.puntero++ - 0x8000000; vale(i >= 0x20000 && i < 0x40000, "dentro de su sector"); p.flash[i] &= x; } });
        }
    }

    static PandaPrograma pp(Panda p) throws Exception { return new PandaPrograma(NAP, COMMA, p, s -> { }); }
    static String falla(Panda p, PandaPrograma.Imagen i) throws Exception { try { pp(p).poner(i); return "bien"; } catch (PandaPrograma.Para e) { return e.clave; } catch (java.io.IOException e) { return "io"; } finally { vale(!p.abierto, "siempre se cierra"); } }

    public static void main(String[] a) throws Exception {
        NAP = Files.readAllBytes(new File(a[0], "panda_nap.bin").toPath()); COMMA = Files.readAllBytes(new File(a[0], "panda_comma.bin").toPath()); new Random(1).nextBytes(OTRA);
        PandaPrograma.Imagen N = PandaPrograma.Imagen.NAP, C = PandaPrograma.Imagen.COMMA;
        // ida, vuelta e ida, como con la primera panda real
        Panda p = new Panda(COMMA);
        for (PandaPrograma.Imagen i : new PandaPrograma.Imagen[]{N, C, N}) { PandaPrograma.Estado e = pp(p).poner(i); vale(e.lleva.equals(i.name()) && e.sana && p.app() == (i == N ? NAP : COMMA), "pone " + i); }
        p = new Panda(COMMA); p.antiguo = true; vale(pp(p).poner(N).sana, "arranque antiguo"); p = new Panda(COMMA); p.antiguo = true; p.softloader = true; p.arranca(); p.tipo = 9; vale(falla(p, N).equals("pp_tipo") && p.borrados == 0, "antiguo y de otro modelo"); p = new Panda(NAP);
        int b = p.borrados; pp(p).poner(N); vale(p.borrados == b, "si ya la lleva, no escribe");
        // las mismas órdenes que la librería de comma (referencia grabada de Panda.flash_static)
        for (PandaPrograma.Imagen i : PandaPrograma.Imagen.values()) {
            p = new Panda(i == N ? COMMA : NAP); p.softloader = true; p.arranca(); p.visto.clear(); U u = new U(p); PandaPrograma.escribe(u, i == N ? NAP : COMMA); try { u.orden(0xD8, 0); } catch (java.io.IOException x) { }
            StringBuilder s = new StringBuilder(); for (String x : p.visto) s.append(x).append('\n');
            vale(s.toString().equals(new String(Files.readAllBytes(new File(a[1], i.name() + ".txt").toPath()))), "igual que la librería: " + i);
        }
        // se para sin haber escrito
        Object[][] m = {{"pp_otra", 0}, {"pp_en_coche", 1}, {"pp_en_coche", 2}, {"pp_tipo", 3}, {"pp_varias", 4}, {"pp_ninguna", 5}, {"pp_no_entra", 6}};
        for (Object[] x : m) { int k = (int) x[1]; p = new Panda(k == 0 ? OTRA : COMMA); if (k == 1) p.mv = 12400; if (k == 2) p.contacto = 1; if (k == 3) p.tipo = 3; if (k == 4) p.cuantas = 2; if (k == 5) p.cuantas = 0; if (k == 6) p.noEntra = true;
            vale(falla(p, N).equals(x[0]) && p.borrados == 0 && p.app() != null, "se para: " + x[0]); }
        byte[] rota = NAP.clone(); rota[50000] ^= 1; try { new PandaPrograma(rota, COMMA, new Panda(COMMA), s -> { }); vale(false, "imagen rota"); } catch (PandaPrograma.Para e) { vale(e.clave.equals("pp_imagen"), "imagen rota"); }
        // no se da por buena lo que contesta mal
        for (int k = 0; k < 4; k++) { p = new Panda(COMMA); if (k == 0) p.noVuelve = true; if (k == 1) p.modo = 37; if (k == 2) p.fallos = 4; if (k == 3) { p.ocultaVuelta = true; } vale(falla(p, N).equals(k == 0 || k == 3 ? "pp_no_vuelve" : "pp_mal"), "no se da por buena " + k); }
        // el cable se cae en cualquier orden, antes o después de que llegue; se desenchufa, se enchufa y siempre se termina, en los dos sentidos
        int casos = 0;
        for (PandaPrograma.Imagen i : PandaPrograma.Imagen.values()) {
            byte[] de = i == N ? COMMA : NAP; Panda q = new Panda(de); pp(q).poner(i); int total = q.ordenes;
            for (int c = 1; c <= total; c++) for (boolean antes : new boolean[]{true, false}) for (PandaPrograma.Imagen luego : PandaPrograma.Imagen.values()) {
                p = new Panda(de); p.corte = c; p.antes = antes; String r = falla(p, i); p.corte = -1;
                if (r.equals("bien")) vale(p.app() == (i == N ? NAP : COMMA), "si dice bien, está bien");
                p.enchufa(); PandaPrograma.Estado e = pp(p).mirar(); vale(e.lleva.equals("ARRANQUE") || e.sana, "tras el corte " + c + " se entiende con ella");
                e = pp(p).poner(luego); vale(e.sana && e.lleva.equals(luego.name()) && p.app() == (luego == N ? NAP : COMMA), "se termina tras el corte " + c); casos++;
            }
        }
        // dos cortes seguidos al azar, sin desenchufar
        Random z = new Random(24);
        for (int k = 0; k < 3000; k++) { p = new Panda(z.nextBoolean() ? COMMA : NAP); for (int j = 0; j < 2; j++) { p.ordenes = 0; p.corte = 1 + z.nextInt(185); p.antes = z.nextBoolean(); falla(p, z.nextBoolean() ? N : C); } p.corte = -1; vale(pp(p).poner(N).sana && p.app() == NAP, "dos cortes"); }
        System.out.println("TODO OK (" + n + ", " + casos + " cortes)");
    }
}
