package ai.flow.modeld;

/** Same 12-channel NC4HW4 values; only the write traversal changes. No allocation. */
public final class C4Packing {
    public static void original(float[] old, float[] current, float[] out, int hw) {
        for(int g=0;g<3;g++) for(int k=0;k<4;k++) {
            int c=4*g+k;
            float[] in=c<6?old:current;
            int base=(c%6)*hw, offset=g*hw*4+k;
            for(int p=0;p<hw;p++) out[offset+4*p]=in[base+p];
        }
    }
    public static void contiguous(float[] old, float[] current, float[] out, int hw) {
        // Groups: old[0..3], old[4..5]+current[0..1], current[2..5].
        int o=0;
        for(int p=0;p<hw;p++) {
            out[o++]=old[p]; out[o++]=old[hw+p];
            out[o++]=old[2*hw+p]; out[o++]=old[3*hw+p];
        }
        for(int p=0;p<hw;p++) {
            out[o++]=old[4*hw+p]; out[o++]=old[5*hw+p];
            out[o++]=current[p]; out[o++]=current[hw+p];
        }
        for(int p=0;p<hw;p++) {
            out[o++]=current[2*hw+p]; out[o++]=current[3*hw+p];
            out[o++]=current[4*hw+p]; out[o++]=current[5*hw+p];
        }
    }
    public static void tiled(float[] old, float[] current, float[] out, int hw) {
        for(int g=0;g<3;g++) for(int start=0;start<hw;start+=256) {
            int end=Math.min(hw,start+256);
            for(int k=0;k<4;k++) {
                int c=4*g+k;
                float[] in=c<6?old:current;
                int base=(c%6)*hw, offset=g*hw*4+k;
                for(int p=start;p<end;p++) out[offset+4*p]=in[base+p];
            }
        }
    }
}
