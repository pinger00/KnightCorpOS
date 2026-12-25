import ai.flow.common.nap.NapLoop;
import ai.flow.common.nap.NapCrucero;

/** El registro 0xFFFD que la app de PREX lee para encender el botón ACC. Sin NapLoop en marcha no hay registro. */
public class AccRegistroTest {
    public static void main(String[] a) {
        if (NapLoop.accRecord() != null) throw new AssertionError("sin NapLoop no debe mandar nada");
        if (NapLoop.ACC_SHARE_ID != 0xFFFD) throw new AssertionError("id");
        if (NapCrucero.FRENA != 6 || NapCrucero.SIGUE != 4) throw new AssertionError("los estados cambiaron: la app y el panel los usan");
        System.out.println("AccRegistroTest OK");
    }
}
