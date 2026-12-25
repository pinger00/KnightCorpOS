package ai.flow.common;

import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** PandaPrograma contra la panda emulada, que ejecuta los binarios reales: su arranque comprueba la firma y su programa contesta.
 *  Uso: PandaRealTest <raw> <panda.py> <arranque.bin> [paso] [desde] — corta el cable en una de cada «paso» órdenes, antes, a medias y después. */
public class PandaRealTest {
    static BufferedReader in; static Writer out; static int n;
    static String di(String s) throws IOException { out.write(s + "\n"); out.flush(); String r = in.readLine(); if (r == null || r.startsWith("PARADA") || r.startsWith("no entiendo")) throw new AssertionError(s.split(" ")[0] + " → " + r); return r; }
    static void vale(boolean b, String q) { if (!b) throw new AssertionError(q); n++; }
    static class U implements PandaPrograma.Usb {
        final String serie; final boolean arr; final int mod; U(String[] e) { mod = Integer.parseInt(e[4]); serie = e[1]; arr = e[3].equals("ddee"); }
        public String serie() { return serie; } public boolean arranque() { return arr; } public int modeloUsb() { return mod; } public void cierra() { }
        String va(String s) throws IOException { String r = di(s); if (r.equals("io")) throw new IOException("cable"); return r.substring(1); }
        public byte[] lee(int p, int v, int l) throws Exception { String h = va("lee " + p + " " + v + " " + l); byte[] b = new byte[h.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16); return b; }
        public void orden(int p, int v) throws Exception { va("orden " + p + " " + v); }
        public void bulto(byte[] d) throws Exception { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x", x)); va("bulto " + s); }
    }
    static final PandaPrograma.Mesa MESA = new PandaPrograma.Mesa() {
        String[] e() throws IOException { return di("estado").split(" "); }
        public PandaPrograma.Usb abre() throws Exception { String[] e = e(); if (e[0].equals("0")) throw new PandaPrograma.Para("nopanda"); return new U(e); }
        public PandaPrograma.Usb espera(String s, boolean a, int seg) throws Exception { String[] e = e(); return e[0].equals("1") && e[1].equals(s) && e[3].equals("ddee") == a ? new U(e) : null; }
        public boolean enArranque() { try { String[] e = e(); return e[0].equals("1") && e[3].equals("ddee"); } catch (IOException x) { return false; } }
    };
    static String pon(PandaPrograma p, PandaPrograma.Imagen i) throws Exception { try { return p.poner(i).sana ? "bien" : "?"; } catch (PandaPrograma.Para e) { return e.clave; } catch (IOException e) { return "io"; } }
    static void es(String img) throws IOException { String[] x = di("programa").split(" "); vale(x[0].equals(img), "lleva " + x[0] + " y no " + img); vale(x[1].equals("0") && x[3].equals("0"), "solo su sector"); vale(x[4].equals("0"), "nunca se escribe sin borrar"); }

    public static void main(String[] a) throws Exception {
        Process pr = new ProcessBuilder("python3", a[1], "linea", a[2], "comma").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in = new BufferedReader(new InputStreamReader(pr.getInputStream())); out = new OutputStreamWriter(pr.getOutputStream());
        PandaPrograma p = new PandaPrograma(Files.readAllBytes(new File(a[0], "panda_nap.bin").toPath()), Files.readAllBytes(new File(a[0], "panda_comma.bin").toPath()), MESA, s -> { });
        PandaPrograma.Imagen N = PandaPrograma.Imagen.NAP, C = PandaPrograma.Imagen.COMMA;
        if (di("estado").contains(" ddee ")) {          // arranque de fábrica: no quiere estos programas; no se le puede borrar nada
            vale(pon(p, N).equals("pp_fabrica") && pon(p, C).equals("pp_fabrica"), "se para con el de fábrica"); es("comma"); vale(di("programa").split(" ")[2].equals("0"), "sin borrar nada"); System.out.println("TODO OK (de fábrica: no se toca)"); pr.destroy(); return;
        }
        for (PandaPrograma.Imagen i : new PandaPrograma.Imagen[]{N, C, N, N, C}) { String r = pon(p, i); vale(r.equals("bien"), "pone " + i + ": " + r); es(i.name().toLowerCase()); }
        di("mv 12400"); vale(pon(p, N).equals("pp_en_coche"), "con 12 V se para"); di("mv 5236"); es("comma");
        int paso = a.length > 3 ? Integer.parseInt(a[3]) : 10, desde = a.length > 4 ? Integer.parseInt(a[4]) : 0, cortes = 0; Map<String, Integer> res = new TreeMap<>();
        for (PandaPrograma.Imagen i : new PandaPrograma.Imagen[]{N, C}) {
            String de = i == N ? "comma" : "nap"; di("nueva " + de); di("corte -1 no"); pon(p, i); int total = Integer.parseInt(di("cuantas"));
            for (int c = 1; c <= total; c++) { boolean clave = c < 18 || c > total - 9; if (clave ? c % Math.min(paso, 4) != desde % Math.min(paso, 4) : c % paso != desde) continue;
                for (String modo : new String[]{"antes", "medio", "despues"}) {
                    di("nueva " + de); di("corte " + c + " " + modo); String r = pon(p, i); di("corte -1 no"); vale(!r.equals("bien"), "un corte nunca se da por bueno"); res.merge(r, 1, Integer::sum);
                    di("enchufa"); PandaPrograma.Estado e = p.mirar(); vale(e.lleva.equals("ARRANQUE") || e.sana, "se entiende tras el corte " + c + " " + modo);
                    PandaPrograma.Imagen luego = (c + modo.length()) % 3 == 0 ? C : N; r = pon(p, luego); vale(r.equals("bien"), "se termina tras " + c + " " + modo + ": " + r); es(luego.name().toLowerCase()); cortes++; }
            }
        }
        System.out.println("TODO OK (" + n + " comprobaciones, " + cortes + " cortes " + res + ")"); pr.destroy();
    }
}
