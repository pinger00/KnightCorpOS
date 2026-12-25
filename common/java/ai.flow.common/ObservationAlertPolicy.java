package ai.flow.common;
/** Compact only the exact disabled unsupported-car startup notice. Never dismiss other alerts. */
public final class ObservationAlertPolicy {
 private ObservationAlertPolicy(){}
 public static boolean compactStartupNoCar(String type,String first,String second,boolean enabled,boolean userPrompt,boolean disabled){
  return !enabled && disabled && userPrompt && "startupNoFw/permanent".equals(type)
   && "Car Unrecognized".equals(first) && "Check comma power connections".equals(second);
 }
}
