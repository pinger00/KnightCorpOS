package ai.flow.modeld;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

/** Exercise actual black-box wraparound and serialization, not a mock logger. */
public final class CajaPairMetadataTest {
    public static void main(String[] args)throws Exception {
        File root=Files.createTempDirectory(new File(args[0]).toPath(),"pair-box-").toFile();
        long[] clock={1_000_000_000L};
        CajaNegra box=new CajaNegra(root,4,()->clock[0]);
        float[] n=new float[CajaNegra.PLANE],w=new float[CajaNegra.PLANE];
        for(int i=0;i<8;i++) {
            long t=1_000_000_000L+i*100_000_000L;
            Arrays.fill(n,i);Arrays.fill(w,100+i);
            if(i==7)box.frame(n,w,t,t,i,2,false,t+10,null,20);
            else box.frame(n,w,t,t,i,2,false,t+10,new double[]{0,0,0},20,t-200_000_000L,t-200_000_000L,true);
        }
        box.request("pair_test",true);clock[0]+=CajaNegra.AFTER_NS;box.tick(null);
        System.out.println("BLACKBOX_TEST="+box.lastWritten);
    }
}
