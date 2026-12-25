import ai.flow.common.nap.*;
import java.io.*;
import java.util.*;

/** 2.15: paramsd (NapParams) en el PC con un viaje grabado por la panda: volante (EPAS_internalSAS), velocidad (ESP_B) y
 *  giro del coche (0x20A ESP_yawRate), todo del CAN y con el lector de NAP. Como NapLoop: carState cada 10 ms y livePose
 *  cada 50 ms con la media del giro de esos 5 ciclos menos el cero aprendido parado (~2,5 s). Salida: un resumen por
 *  minuto (desvío rápido y medio, velocidad) y el desvío final. Uso: ParamsdReplay can.csv [desvío_inicial_grados]. */
public class ParamsdReplay {
    static final double ALFA = Double.parseDouble(System.getenv().getOrDefault("ALFA", "0.0005"));   // aprendizaje del cero parado por paso de 50 ms
    public static void main(String[] a) throws Exception {
        double off0 = a.length > 1 ? Double.parseDouble(a[1]) : 0.117281;
        NapParams p = new NapParams(13.3, 13.529368, 1.0, Math.toRadians(off0));
        p.minLearnSpeed = 10.0;   // NapParams.LOW_ACTIVE_SPEED, como NapLoop
        NapCan.Parser ch = new NapCan.Parser(0, new NapCan.Msg[]{NapDbc.ESP_B, NapDbc.BrakeMessage, NapDbc.EPAS_sysStatus}, new double[]{Double.NaN, Double.NaN, Double.NaN});
        double wall0 = 0; List<int[]> ad = new ArrayList<>(); List<byte[]> da = new ArrayList<>();
        double cyc = -1, sumYaw = 0, bias = 0.0040, ultimo20a = -1; int nYaw = 0, pc = 0; double lastMin = -1, vSum = 0; int vN = 0;
        PrintWriter cada = System.getenv("CADA_S") != null ? new PrintWriter(new FileWriter(System.getenv("CADA_S"))) : null; double ultS = -1;
        BufferedReader r = new BufferedReader(new FileReader(a[0]), 1 << 20);
        String l;
        while ((l = r.readLine()) != null) {
            if (l.startsWith("# reloj,0")) { String[] c = l.substring(8).split(","); wall0 = Long.parseLong(c[2]) / 1e3 - Double.parseDouble(c[0]); continue; }
            if (l.isEmpty() || l.charAt(0) == '#' || l.startsWith("t_s")) continue;
            String[] c = l.split(",");
            if (c.length < 4 || !c[1].equals("0")) continue;
            double t = Double.parseDouble(c[0]);
            if (cyc < 0) cyc = t;
            while (t >= cyc + 0.01) {   // cierra el ciclo de 10 ms
                int n = ad.size(); int[] addr = new int[n]; byte[][] dat = new byte[n][]; int[] src = new int[n];
                for (int k = 0; k < n; k++) { addr[k] = ad.get(k)[0]; dat[k] = da.get(k); }
                ch.update((long) (cyc * 1e9), addr, dat, src, n); ad.clear(); da.clear();
                double v = ch.vl(NapDbc.ESP_B, "ESP_vehicleSpeed") / 3.6, st = -ch.vl(NapDbc.EPAS_sysStatus, "EPAS_internalSAS");
                double yaw = ch.vl(NapDbc.BrakeMessage, "ESP_yawRate");
                p.carState(cyc, (float) st, (float) v);
                for (int k = 0; k < n; k++) if (addr[k] == 0x20a) ultimo20a = cyc;
                if (cyc - ultimo20a < 0.1 && Math.abs(yaw) < 1.9) { sumYaw += yaw; nYaw++; }
                if (++pc >= 5) {
                    pc = 0; boolean ok = nYaw > 0; double y = ok ? sumYaw / nYaw : 0; sumYaw = 0; nYaw = 0;
                    if (ok && v < 0.01) bias += ALFA * (y - bias);
                    p.livePose(cyc + 1e-6, -(y - bias), 0.01, ok, 0.0, Math.toRadians(1.4), true, true);
                    p.publish();
                }
                vSum += v; vN++;
                if (cada != null && cyc - ultS >= 1) { ultS = cyc; cada.printf(Locale.ROOT, "%.1f,%.2f,%.3f,%.3f%n", wall0 + cyc, v, p.angleOffsetDeg, p.angleOffsetAverageDeg); }
                double min = Math.floor((wall0 + cyc) / 60);
                if (min != lastMin) {
                    if (lastMin >= 0) System.out.printf(Locale.ROOT, "%tR v=%3.0f desvio=%+.2f medio=%+.2f cero=%+.4f%n", (long) (lastMin * 60000), vSum / vN * 3.6, p.angleOffsetDeg, p.angleOffsetAverageDeg, bias);
                    lastMin = min; vSum = 0; vN = 0;
                }
                cyc += 0.01;
            }
            int id = Integer.parseInt(c[2], 16);
            if (id == 0x155 || id == 0x20a || id == 0x370) { ad.add(new int[]{id}); da.add(hex(c[3])); }
        }
        if (cada != null) cada.close();
        System.out.printf(Locale.ROOT, "FINAL desvio=%+.3f medio=%+.3f relacion=%.3f%n", p.angleOffsetDeg, p.angleOffsetAverageDeg, p.steerRatio);
    }
    static byte[] hex(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
}
