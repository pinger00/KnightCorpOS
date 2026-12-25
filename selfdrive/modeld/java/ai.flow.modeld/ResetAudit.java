package ai.flow.modeld;
/** Diagnostics only. Each instance has one thread owner; published JSON strings are immutable. */
public final class ResetAudit {
 public static final int INIT=1,CAL=2,WIDE_GEOMETRY=4,GEOMETRY=8,OPTICS=16,CLOCK_SOURCE=32,BACKWARDS=64,GAP=128,UPSTREAM=256;
 private static final String[] NAMES={"inicio","calibracion","geometria_amplia","dimensiones","optica","fuente_reloj","tiempo_retrocede","hueco_500ms","epoca_preparacion"};
 private final long[] counts=new long[NAMES.length]; private long sequence; private double[] lastAngles;
 private String latest="null";
 private static String number(double v){return Double.isFinite(v)?Double.toString(v):"null";}
 public String record(int mask,long epoch,long capture,long previous,int frame,int calVersion,double[] angles){
  if(mask==0)return latest;
  sequence++;StringBuilder b=new StringBuilder(640);
  b.append("{\"secuencia\":").append(sequence).append(",\"epoca\":").append(epoch).append(",\"mascara\":").append(mask)
   .append(",\"captura_ns\":").append(capture).append(",\"captura_anterior_ns\":").append(previous)
   .append(",\"frame\":").append(frame).append(",\"cal_version\":").append(calVersion).append(",\"motivos\":[");
  boolean comma=false;
  for(int i=0;i<NAMES.length;i++)if((mask&(1<<i))!=0){counts[i]++;if(comma)b.append(',');b.append('"').append(NAMES[i]).append('"');comma=true;}
  b.append("],\"conteos\":{");
  for(int i=0;i<NAMES.length;i++){if(i>0)b.append(',');b.append('"').append(NAMES[i]).append("\":").append(counts[i]);}
  b.append("},\"delta_cal_rpy_deg\":[");
  for(int i=0;i<3;i++){if(i>0)b.append(',');b.append(number(angles!=null&&lastAngles!=null?Math.toDegrees(angles[i]-lastAngles[i]):Double.NaN));}
  b.append("]}");if(angles!=null)lastAngles=angles.clone();latest=b.toString();return latest;
 }
}
