import ai.flow.common.nap.ReplayCadena;

/** La cadena entera del crucero adaptativo con 40 s de un viaje real (CAN de la panda y el coche de delante que
 *  vio la cámara). En la 2.09 el pedal VIRTUAL del crucero (DI_pedalPos 13–18 %) contaba como pie del conductor y no salió
 *  ni un toque en todo el día. Aquí deben salir toques de bajar, y la guarda de la panda debe dejarlos pasar. */
public class CruceroCadenaTest {
    public static void main(String[] x) throws Exception {
        String d = x.length > 0 ? x[0] : "evals/nap-control/datos/crucero/";
        int[] r = ReplayCadena.correr(d + "can.csv", d + "crucero.csv", 1000000000000L, 0.000118, false);
        System.out.printf("viaje real: %d toques de bajar, %d de subir, %d rechazados por la guarda, %d que el pedal virtual bloqueaba%n", r[0], r[1], r[2], r[3]);
        // 2.17: por encima de la fijada con el motor reteniendo (nosotros bajándola) NO es pie; con el motor empujando, sí.
        boolean[] a = ReplayCadena.casosAcelera();
        boolean pie = !a[0] && !a[1] && !a[2] && a[3] && a[4] && !a[5];
        System.out.printf("pie del conductor (fijada 80): 84/−25 Nm %s, 86/−12 %s, 80,5/+50 %s, 84/+45 %s, 95/+60 %s, 84/+10 %s%n", a[0], a[1], a[2], a[3], a[4], a[5]);
        boolean ok = pie && r[0] >= 3 && r[2] == 0 && r[3] >= 3;
        System.out.println(ok ? "CruceroCadenaTest OK" : "CruceroCadenaTest FALLA");
        if (!ok) System.exit(1);
    }
}
