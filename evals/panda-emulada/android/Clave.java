package ai.flow.common;
/** La clave para la semilla simulada y la huella de la lectura parcheada. */
public class Clave { public static void main(String[] a) throws Exception { System.out.println(EpasFlasher.hex(EpasFlasher.securityAccessKey(EpasEnsayo.Simulada.SEMILLA)));
 byte[] o = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(a[0])); EpasFlasher f = new EpasFlasher(new java.io.File(a[1]), new java.io.File(a[2]), s -> { });
 byte[] e = f.updateChecksums(f.patchFirmware(o.clone(), EpasFlasher.FW_START_ADDR, false), EpasFlasher.FW_START_ADDR, false); System.out.println("esperado sha " + EpasGuard.digest("SHA-256", java.nio.file.Files.write(java.nio.file.Paths.get(a[1], "x"), e).toFile()).substring(0, 16)); } }
