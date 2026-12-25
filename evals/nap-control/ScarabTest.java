import ai.flow.common.NapLateral;
import ai.flow.common.ModeloElegido;
import ai.flow.common.nap.NapDesire;

/** 1.76: lo que cambia con Scarab. Curvatura desde la orden lateral (modeld de openpilot 1.0) y las 33 casillas del deseo. */
public class ScarabTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "MAL  ") + what); if (!ok) System.exit(1); }
    public static void main(String[] a) {
        check(!ModeloElegido.SCARAB, "sin fichero de selección: 0.11.1");
        NapLateral l = new NapLateral(13.3);
        check(Math.abs(l.accion(1.8f, 12.0) - 1.8 / 144) < 1e-8, "curvatura = a / v²");
        check(Math.abs(l.accion(1.0f, 1.0) - 1.0 / 6.25) < 1e-8, "por debajo de 2,5 m/s se divide por 2,5²");
        double antes = l.desiredCurvature(); l.accion(9f, 0.2); check(l.desiredCurvature() == antes, "parado: se queda la anterior");
        for (int n : new int[]{25, 33}) {
            NapDesire d = new NapDesire(); long t = 100_000_000_000L; d.push(0, t); d.push(3, t + 1);
            float[] b = new float[n * 8];
            d.fill(b, t + 2); check(b[(n - 1) * 8 + 3] == 1f, n + " casillas: el pulso de ahora va en la última");
            d.fill(b, t + 1 + (n - 1) * 200_000_000L); check(b[3] == 1f, n + " casillas: el más antiguo, en la primera");
            d.fill(b, t + 1 + n * 200_000_000L); float s = 0; for (float x : b) s += x; check(s == 0, n + " casillas: después se olvida");
        }
    }
}
