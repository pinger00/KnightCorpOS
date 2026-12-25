package ai.flow.common.nap;

import java.util.*;

/** Guarda de la imitación de palanca (tras DI_w124_cruiseFault): se prueba stockCc a 100 Hz con el estado del crucero
 *  puesto a mano. Lo que sale al coche: CANCEL solo con el crucero ENABLED; SET_ACCEL solo desde STANDBY y como mucho dos
 *  por doble tirón; nada en 10 s tras un FAULT; nunca más de 6 cada 30 s, se tire lo que se tire. */
public final class CcGuardaTest {
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "MAL  ") + what); if (!ok) System.exit(1); }
    static final int OFF = NapDbc.DI_cruiseState_OFF, STBY = NapDbc.DI_cruiseState_STANDBY, ENAB = NapDbc.DI_cruiseState_ENABLED,
            FAULT = NapDbc.DI_cruiseState_FAULT;
    NapControl c = new NapControl(); int cancels, sets;
    { c.vEgo = 13; boton(true); }   // 47 km/h, como; botón del crucero (LED) encendido
    void boton(boolean on) { c.msgStw[1] = on ? 1 : 0; }   // VSL_Enbl_Rq es la señal 1 de STW_ACTN_RQ
    void run(int frames) {
        for (int i = 0; i < frames; i++) {
            List<NapControl.Tx> out = new ArrayList<>(); c.stockCc(out);
            for (NapControl.Tx t : out) { int lev = t.dat[0] & 0x3f; if (lev == NapControl.CANCEL) cancels++; else if (lev == NapControl.SET_ACCEL) sets++; else check(false, "palanca rara " + lev); }
            c.frame++;
        }
    }
    void dobleTiron() { c.ccEngageNeeded = true; }
    void tironSimple() { c.ccCancelNeeded = true; }

    public static void main(String[] a) {
        CcGuardaTest t = new CcGuardaTest();
        t.c.diCruiseState = STBY; t.tironSimple(); t.run(200);
        check(t.cancels == 0, "tirón simple con el crucero en STANDBY: no se imita CANCEL (no hay nada que cancelar)");
        t.c.diCruiseState = OFF; t.tironSimple(); t.run(200);
        check(t.cancels == 0, "tirón simple con el crucero OFF: tampoco");
        t.c.diCruiseState = STBY; t.tironSimple(); t.run(12); t.c.diCruiseState = ENAB; t.run(200);
        check(t.cancels == 1, "tirón simple que pone el crucero de serie: un CANCEL, como NAP");

        t = new CcGuardaTest(); t.c.diCruiseState = STBY; t.dobleTiron(); t.run(300);
        check(t.sets == 2, "doble tirón y el crucero no responde: dos SET_ACCEL (NAP mandaba cinco), no " + t.sets);
        check(t.c.ccAvisoN == 1 && t.c.ccAviso.contains("ponlo tú"), "y avisa: " + t.c.ccAviso);

        t = new CcGuardaTest(); t.c.diCruiseState = STBY; t.dobleTiron(); t.run(25); t.c.diCruiseState = ENAB; t.run(300);
        check(t.sets == 1 && t.c.ccAvisoN == 0, "si el crucero se pone tras el primero, no manda más ni avisa");

        t = new CcGuardaTest(); t.c.diCruiseState = STBY; t.tironSimple(); t.run(3); t.dobleTiron(); t.c.diCruiseState = ENAB; t.run(300);
        check(t.cancels == 0 && t.sets == 0, "doble tirón rápido con el crucero ya puesto: ni CANCEL ni SET_ACCEL (no se lo quita)");

        t = new CcGuardaTest(); t.c.diCruiseState = OFF; t.dobleTiron(); t.run(300);
        check(t.sets == 0 && t.c.ccAvisoN == 1, "doble tirón con el crucero OFF: nada y aviso");

        t = new CcGuardaTest(); t.c.diCruiseState = FAULT; t.run(10); t.c.diCruiseState = STBY; t.dobleTiron(); t.run(300);
        check(t.sets == 0 && t.c.ccAviso.contains("fallo"), "con el crucero recién en FAULT no se imita nada: " + t.c.ccAviso);
        t.run(1000); t.dobleTiron(); t.run(300);
        check(t.sets == 2, "10 s después vuelve a intentarlo");

        t = new CcGuardaTest(); t.c.diCruiseState = STBY;
        for (int i = 0; i < 20; i++) { t.tironSimple(); t.run(15); t.c.diCruiseState = ENAB; t.run(15); t.c.diCruiseState = STBY; t.dobleTiron(); t.run(100); }
        check(t.cancels + t.sets <= 6, "20 dobles tirones seguidos en 26 s: " + (t.cancels + t.sets) + " imitadas (máximo 6 cada 30 s)");
        int antes = t.cancels + t.sets; t.run(3000); t.dobleTiron(); t.run(300);
        check(t.cancels + t.sets > antes, "pasados 30 s vuelve a poder");

        t = new CcGuardaTest(); t.boton(false); t.c.diCruiseState = STBY; t.dobleTiron(); t.run(300);
        check(t.sets == 0 && t.c.ccAviso.contains("Botón"), "botón del crucero apagado: doble tirón sin ninguna orden de velocidad, aviso: " + t.c.ccAviso);
        t.tironSimple(); t.run(12); t.c.diCruiseState = ENAB; t.run(200);
        check(t.cancels == 0, "botón apagado: tampoco CANCEL aunque el coche diga crucero puesto");
        check(t.c.botonCrucero() == false, "y NapHands tampoco puede bajar el crucero (botonCrucero = falso)");

        // barrera final en NapDriver: una 0x45 sin el bit del botón no sale; la dirección sí
        List<NapControl.Tx> l = new ArrayList<>();
        l.add(new NapControl.Tx(0x488, 0, new byte[]{1, 2, 0x40, 4})); l.add(new NapControl.Tx(0x214, 0, new byte[]{1, 0, 0x17}));
        l.add(new NapControl.Tx(0x45, 0, new byte[]{0x10, (byte) 0xff, 0, 0, 0, 0, 0, 0}));
        List<NapControl.Tx> r = NapUsbGuard.sinPalancaSinBoton(l);
        check(r.size() == 2 && r.get(0).addr == 0x488 && r.get(1).addr == 0x214, "barrera: palanca sin botón quitada, dirección y EPAS siguen");
        l.set(2, new NapControl.Tx(0x45, 0, new byte[]{0x50, (byte) 0xff, 0, 0, 0, 0, 0, 0}));
        check(NapUsbGuard.sinPalancaSinBoton(l).size() == 3, "barrera: con el botón encendido sí sale");
        System.exit(0);
    }
}
