package ai.flow.modeld;
/** Single preparation-thread owner. A frame carries this generation, never later global state.
 *  A calibration update alone no longer starts a new generation (1.01): in real trips it caused
 *  22 of the 40 history resets while driving and a third of the time without a plan, for changes of a few hundredths
 *  of a degree. openpilot keeps its history across calibration updates too; each frame is still warped with the
 *  calibration it was prepared with. CAL is still recorded when another cause resets. */
public final class PreparationEpoch {
 private final long maxGap; private boolean initialized, real, sof;
 private int cal,wide,w,h,stride; private long previous, generation;
 public PreparationEpoch(long maxGapNs){if(maxGapNs<=0)throw new IllegalArgumentException();maxGap=maxGapNs;}
 public static final class Decision {public final long generation;public final boolean reset; public final int reasons; public final long previousNs;
  Decision(long g,boolean r,int why,long prev){generation=g;reset=r;reasons=why;previousNs=prev;}}
 public Decision accept(int c,int wg,int width,int height,int rowStride,boolean realWide,boolean captureClock,long t){
  if(t<0)throw new IllegalArgumentException("negative capture time");
  boolean reset=!initialized||wide!=wg||w!=width||h!=height||stride!=rowStride||real!=realWide||sof!=captureClock||t<previous||t-previous>maxGap;
  int reasons=0; long prev=initialized?previous:-1;
  if(!initialized) reasons=ResetAudit.INIT;
  else {
   if(cal!=c)reasons|=ResetAudit.CAL;
   if(wide!=wg)reasons|=ResetAudit.WIDE_GEOMETRY;
   if(w!=width||h!=height||stride!=rowStride)reasons|=ResetAudit.GEOMETRY;
   if(real!=realWide)reasons|=ResetAudit.OPTICS;
   if(sof!=captureClock)reasons|=ResetAudit.CLOCK_SOURCE;
   if(t<previous)reasons|=ResetAudit.BACKWARDS;
   if(t-previous>maxGap)reasons|=ResetAudit.GAP;
  }
  if(!reset)reasons=0;   // a calibration-only change is not a reset (see above)
  if(reset)generation=Math.addExact(generation,1);
  initialized=true;cal=c;wide=wg;w=width;h=height;stride=rowStride;real=realWide;sof=captureClock;previous=t;
  return new Decision(generation,reset,reasons,prev);
 }
}
