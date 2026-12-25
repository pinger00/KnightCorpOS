package ai.flow.android.routes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** File ownership rules kept independent of Android so failure cases can be exercised on disk. */
public final class SegmentOutputFinalizer {
    public interface Inspector { boolean hasVideo(File file); }
    public static final class Result {
        public final int number;
        public final File file;
        public final boolean valid, unusedEmpty;
        Result(int number, File file, boolean valid, boolean unusedEmpty) {
            this.number=number;this.file=file;this.valid=valid;this.unusedEmpty=unusedEmpty;
        }
    }
    public static final class Report {
        public final List<Result> outputs=new ArrayList<>();
        public int lastReserved, pendingRecovery;
    }
    public static Report finish(List<File> files, File queued, boolean released,
                                boolean stoppedOk, Inspector inspector) {
        Report report=new Report();
        for(File partial:files) {
            String name=partial.getName();
            if(!name.matches("[0-9]+\\.partial\\.mp4"))throw new IllegalArgumentException("Unexpected segment name");
            int number=Integer.parseInt(name.substring(0,name.indexOf('.')));
            report.lastReserved=Math.max(report.lastReserved,number);
            boolean valid=false, unused=false;
            File result=partial;
            // No file inspection or renaming while the recorder can still own its descriptors.
            if(released) {
                unused=partial.equals(queued)&&(!partial.exists()||partial.length()==0);
                if(unused&&partial.exists()&&!partial.delete())unused=false;
                if(!unused&&stoppedOk&&inspector.hasVideo(partial)) {
                    File target=new File(partial.getParentFile(),name.replace(".partial.mp4",".mp4"));
                    if(!target.exists()&&partial.renameTo(target)){valid=true;result=target;}
                }
            }
            if(!valid&&!unused)report.pendingRecovery++;
            report.outputs.add(new Result(number,result,valid,unused));
        }
        return report;
    }
    private SegmentOutputFinalizer() {}
}
