package ai.flow.android.debug;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.HashMap;
import java.util.Map;

/** Diagnostic-only sampled thermal zones. Names and access depend on the device and SELinux. */
public final class ThermalSensors {
 private ThermalSensors() {}
 static Double parseCelsius(String text) {
  if (text == null) return null;
  try {
   double value=Double.parseDouble(text.trim());
   if(!Double.isFinite(value))return null;
   // This device exposes both integer Celsius and millidegrees, depending on zone.
   if(Math.abs(value)>=200) value/=1000.0;
   return value >= -20 && value <= 150 ? value : null;
  } catch (RuntimeException ignored) { return null; }
 }
 private static String line(File file) {
  try (BufferedReader reader=new BufferedReader(new FileReader(file))) { return reader.readLine(); }
  catch (Exception ignored) { return null; }
 }
 static Map<String,Double> read(File root) {
  Map<String,Double> result=new HashMap<>();
  File[] dirs;
  try { dirs=root.listFiles(); } catch (SecurityException ignored) { return result; }
  if(dirs==null)return result;
  for(File dir:dirs) {
   if(!dir.getName().matches("thermal_zone[0-9]+"))continue;
   String name=line(new File(dir,"type"));
   if(name==null || !(name.equals("soc_thermal") || name.equals("cluster0") || name.equals("cluster1")))continue;
   Double value=parseCelsius(line(new File(dir,"temp")));
   if(value!=null)result.put(name,value);
  }
  return result;
 }
}
