package ai.flow.modeld;

/** Del plan publicado a la línea azul, por el mismo camino que la pantalla, con el tamaño de 0.11.1 y el de Scarab. */
public final class LineaAzulTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok  " + what); }
    static boolean dibuja(int n) {
        long t = 1_000_000_000L, b = 500_000_000L;
        PublishedPolicySnapshot s = new PublishedPolicySnapshot("prueba"); s.resume(t - 10);
        PolicyDisplayBridge br = new PolicyDisplayBridge(s, 4); br.resume(t - 10);
        PlanEpochGate g = new PlanEpochGate(); PlanEpochGate.Request r = g.request(g.reset(), t, t);
        float[] v = new float[n]; for (int i = 0; i < 33; i++) { v[i * 15] = i; v[i * 15 + 1] = i * .1f; }
        PlanEpochGate.Plan p = g.publishLiveAndRead(r, v, t + 1, b);
        s.record(s.context(r, 1, 7), p, t, t, t + 1, t + 2, b);
        br.record(br.token(), 1, t + 2, 7, t, true, t + 3, b);
        PolicyDisplayBridge.Projection q = br.bind(1, t + 2, t + 3, b);
        PolicyDisplayPath path = new PolicyDisplayPath();
        if (q == null) throw new AssertionError("la preparación de la prueba no vale");
        if (path.refresh(br, q, t + 4, b) != PolicyDisplayPath.CHANGED || !path.usable(br, q, t + 4, b)) return false;
        java.util.ArrayList<float[]> o = new java.util.ArrayList<>(); for (int i = 0; i < 3; i++) o.add(new float[33]);
        path.copyPosition(o, 0f);
        return o.get(0)[32] == 32f && Math.abs(o.get(1)[32] - 3.2f) < 1e-5;
    }
    public static void main(String[] a) {
        check(dibuja(1000), "línea azul con 0.11.1 (1000 valores)");
        check(dibuja(1151), "línea azul con Scarab (1151 valores)");
        check(!dibuja(999) && !dibuja(1576), "otros tamaños: no se dibuja");
    }
}
