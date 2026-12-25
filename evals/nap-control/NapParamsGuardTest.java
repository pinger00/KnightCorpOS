import ai.flow.common.nap.NapParams;

/** (incidente 11:48): las protecciones de PrexPilot sobre paramsd. Con datos incoherentes (volante girado y el móvil
 *  sin giro), sin protección el desvío se dispara; con minLearnSpeed=10 m/s a 3 m/s, o con el CAN congelado a 20
 *  m/s, el desvío no se mueve. Por defecto (paridad) NapParams aprende igual que NAP. */
public class NapParamsGuardTest {
    static double run(double v, boolean fresh, double minSpeed) {
        NapParams p = new NapParams(13.3, 13.3, 1.0, 0.0);
        p.minLearnSpeed = minSpeed; p.inputsFresh = fresh;
        double t = 0;
        for (int i = 0; i < 20 * 60; i++) {           // 60 s a 20 Hz
            for (int k = 0; k < 5; k++) { t += 0.01; p.carState(t, 20f, (float) v); }
            p.livePose(t + 1e-6, 0.0, 0.01, true, 0.0, Math.toRadians(1.4), true, true);
            p.publish();
        }
        return p.angleOffsetAverageDeg;
    }
    public static void main(String[] a) {
        double sinProteccion = run(3, true, 1.0), lento = run(3, true, 10.0), congelado = run(20, false, 10.0), bueno = run(20, true, 10.0);
        System.out.printf("desvío medio tras 60 s: sin protección %.2f°, a 3 m/s %.2f°, CAN congelado %.2f°, 20 m/s vivo %.2f°%n",
                sinProteccion, lento, congelado, bueno);
        // 2.10: borrar lo aprendido (botón de Opciones) vuelve a fábrica.
        ai.flow.common.nap.NapParams q = new ai.flow.common.nap.NapParams(13.3, 15.0, 1.0, Math.toRadians(1.5));
        q.publish(); double antesOff = q.angleOffsetAverageDeg, antesSr = q.steerRatio;
        q.olvidar(13.3);
        boolean olvida = Math.abs(antesOff - 1.5) < 1e-6 && Math.abs(antesSr - 15.0) < 1e-6 && Math.abs(q.angleOffsetAverageDeg) < 1e-9 && Math.abs(q.angleOffsetDeg) < 1e-9 && Math.abs(q.steerRatio - 13.3) < 1e-6;
        System.out.printf("olvidar: antes %.2f° y relación %.2f, después %.2f° y %.2f%n", antesOff, antesSr, q.angleOffsetAverageDeg, q.steerRatio);
        // 2.14: «PREX, reset» vuelve al volante bueno; el mensaje solo vale desde el punto de acceso.
        q = new ai.flow.common.nap.NapParams(13.3, 13.51, 1.0, Math.toRadians(0.89));
        q.restaurar(ai.flow.common.nap.NapLoop.VOLANTE_BUENO_RELACION, ai.flow.common.nap.NapLoop.VOLANTE_BUENO_DESVIO);
        boolean restaura = Math.abs(q.angleOffsetAverageDeg - 0.117281) < 1e-4 && Math.abs(q.angleOffsetDeg - 0.117281) < 1e-4 && Math.abs(q.steerRatio - 13.529368) < 1e-4;
        System.out.printf("reset: de +0,89° a %+.3f°, relación %.3f%n", q.angleOffsetDeg, q.steerRatio);
        boolean msg = false;
        try {
            java.net.InetAddress gw = java.net.InetAddress.getByName("192.168.43.1"), otro = java.net.InetAddress.getByName("192.168.43.9");
            byte[] m = "PXW1volante0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            msg = ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.VOLANTE_RESET, m, m.length, gw, gw)
                && !ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.VOLANTE_RESET, m, m.length, otro, gw)
                && !ai.flow.common.nap.NapPrepare.accept(m, m.length, gw, gw)   // no es «prepara»
                && !ai.flow.common.nap.NapPrepare.accept(ai.flow.common.nap.NapPrepare.VOLANTE_CALIBRA, m, m.length, gw, gw);   // ni «calibra»
        } catch (Exception e) { System.out.println(e); }
        System.out.println("mensaje PXW1volante0: " + (msg ? "solo del punto de acceso, distinto de prepara" : "MAL"));
        // 2.15: giro del coche en 0x20A (ESP_yawRate 32|12 Intel ×0,001 −2): crudo 2004 = +0,004 rad/s (el cero medido parado)
        // y 2504 = +0,504; y el freno del conductor de la misma trama sigue igual.
        boolean giro = false;
        {
            ai.flow.common.nap.NapCan.Parser ch = new ai.flow.common.nap.NapCan.Parser(0, new ai.flow.common.nap.NapCan.Msg[]{ai.flow.common.nap.NapDbc.BrakeMessage}, new double[]{Double.NaN});
            byte[] d = new byte[8]; d[0] = (byte) (2 << 2); d[4] = (byte) (2004 & 0xFF); d[5] = (byte) (2004 >> 8);
            ch.update(1_000_000_000L, new int[]{0x20a}, new byte[][]{d}, new int[]{0}, 1);
            double y0 = ch.vl(ai.flow.common.nap.NapDbc.BrakeMessage, "ESP_yawRate"), fr = ch.vl(ai.flow.common.nap.NapDbc.BrakeMessage, "driverBrakeStatus");
            d[4] = (byte) (2504 & 0xFF); d[5] = (byte) (2504 >> 8);
            ch.update(1_020_000_000L, new int[]{0x20a}, new byte[][]{d}, new int[]{0}, 1);
            double y1 = ch.vl(ai.flow.common.nap.NapDbc.BrakeMessage, "ESP_yawRate");
            boolean reciente = ch.recibido(ai.flow.common.nap.NapDbc.BrakeMessage, 100_000_000L);
            ch.update(1_300_000_000L, new int[0], new byte[0][], new int[0], 0);
            boolean viejo = !ch.recibido(ai.flow.common.nap.NapDbc.BrakeMessage, 100_000_000L);
            giro = Math.abs(y0 - 0.004) < 1e-9 && Math.abs(y1 - 0.504) < 1e-9 && fr == 2 && reciente && viejo;
            System.out.printf("giro del coche 0x20A: %+.3f y %+.3f rad/s, freno %s, fresco %s/caduca %s%n", y0, y1, fr, reciente, viejo);
        }
        // 2.16: arranque con la referencia (opción A), no con el último aprendido
        double i1 = ai.flow.common.nap.NapLoop.desvioInicio(0.89, null, false), i2 = ai.flow.common.nap.NapLoop.desvioInicio(0.89, "-0.250000\n", false),
               i3 = ai.flow.common.nap.NapLoop.desvioInicio(0.89, "basura", false), i4 = ai.flow.common.nap.NapLoop.desvioInicio(0.89, "7.5", false), i5 = ai.flow.common.nap.NapLoop.desvioInicio(0.89, "-0.25", true);
        boolean inicio = Math.abs(i1 - 0.117281) < 1e-9 && Math.abs(i2 + 0.25) < 1e-9 && Math.abs(i3 - 0.117281) < 1e-9 && Math.abs(i4 - 0.117281) < 1e-9 && Math.abs(i5 - 0.89) < 1e-9;
        System.out.printf("arranque del volante: fábrica %+.3f, calibrado %+.3f, roto %+.3f, absurdo %+.3f, último pedido %+.3f%n", i1, i2, i3, i4, i5);
        boolean ok = inicio && giro && restaura && msg && olvida && Math.abs(sinProteccion) > 0.5 && Math.abs(lento) < 1e-9 && Math.abs(congelado) < 1e-9 && Math.abs(bueno) > 0.5;
        System.out.println(ok ? "NapParamsGuardTest OK" : "NapParamsGuardTest FALLA");
        if (!ok) System.exit(1);
    }
}
