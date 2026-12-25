package ai.flow.modeld;

import java.io.BufferedReader;
import java.io.FileReader;

/** Linux scheduler counters for the calling policy coordinator, not all MNN workers. */
final class PolicyRuntimeStats {
 static final boolean ENABLED=new java.io.File("/sdcard/flowpilot/policy-runtime-prueba").isFile();
 static final class Sample {
  final long atNs,cpuNs,waitNs,slices,readNs;
  Sample(long at,long cpu,long wait,long slices,long cost){atNs=at;cpuNs=cpu;waitNs=wait;this.slices=slices;readNs=cost;}
 }
 static Sample parse(String text,long at,long cost){
  try {
   String[] p=text.trim().split("\\s+");if(p.length!=3)return null;
   long cpu=Long.parseLong(p[0]),wait=Long.parseLong(p[1]),slices=Long.parseLong(p[2]);
   return cpu<0||wait<0||slices<0?null:new Sample(at,cpu,wait,slices,cost);
  }catch(RuntimeException e){return null;}
 }
 static Sample take(){
  if(!ENABLED)return null;
  long start=System.nanoTime();
  try(BufferedReader r=new BufferedReader(new FileReader("/proc/thread-self/schedstat"))){
   String text=r.readLine();long end=System.nanoTime();return parse(text,end,end-start);
  }catch(Exception e){return null;}
 }
 static String json(Sample a,Sample b){
  if(a==null||b==null||b.atNs<a.atNs||b.cpuNs<a.cpuNs||b.waitNs<a.waitNs||b.slices<a.slices)
   return "{\"contadores_disponibles\":false}";
  return "{\"contadores_disponibles\":true,\"ventana_ms\":"+(b.atNs-a.atNs)/1e6+
   ",\"cpu_hilo_ms\":"+(b.cpuNs-a.cpuNs)/1e6+",\"cola_linux_ms\":"+(b.waitNs-a.waitNs)/1e6+
   ",\"turnos\":"+(b.slices-a.slices)+",\"lecturas_ms\":"+(a.readNs+b.readNs)/1e6+"}";
 }
}
