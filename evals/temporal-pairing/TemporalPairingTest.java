import ai.flow.common.FrameRing;
import ai.flow.modeld.FrameCadence;
import ai.flow.modeld.TemporalPairContext;
import ai.flow.modeld.TemporalPairHistory;
import java.nio.ByteBuffer;
import java.util.IdentityHashMap;

/** Hardware-free contracts against the actual production classes, real direct
 * buffers and StampedLocks. No mocked camera ownership or Python cadence. */
public final class TemporalPairingTest {
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static long publish(FrameRing r,int id,long t) {
        ByteBuffer b=r.beginWrite();check(b!=null,"unexpected busy slot");
        b.putInt(0,id);long a=r.writingAddress();r.endWrite(id,t);return a;
    }
    static TemporalPairHistory.Frame image(long t,int id,boolean support) {
        return new TemporalPairHistory.Frame(t,new float[]{id},new float[]{id},support);
    }
    static void leases() {
        FrameRing r=new FrameRing(16);long a=0;
        for(int i=0;i<8;i++)a=publish(r,i,1_000_000_000L+i*50_000_000L);
        try(FrameRing.Lease cur=r.lease(a,7)) {
            check(cur!=null,"current lease");
            // A later publication can carry an older timestamp after a reset.
            // It is never a previous image of the already leased current one.
            publish(r,8,1_150_000_000L);
            try(FrameRing.Lease old=cur.previous(200_000_000L,25_000_000L,0,0)) {
                check(old!=null&&old.frameId==3&&old.sequence<cur.sequence,"selected future publication after clock regression");
            }
            FrameRing replacement=new FrameRing(16);
            publish(replacement,99,1_150_000_000L);
            try(FrameRing.Lease old=cur.previous(200_000_000L,25_000_000L,1_000_000_000L)) {
                check(old!=null && old.frameId==3 && old.pixels().getInt(0)==3,"wrong old pixels/source");
                check(old.source()==r,"global ring replacement crossed source");
                check(cur.previous(200_000_000L,25_000_000L,1_200_000_000L)==null,"crossed reset boundary");
                for(int i=9;i<11;i++)publish(r,i,1_000_000_000L+i*50_000_000L);
                // 1.36: the writer skips leased slots instead of refusing; what must hold is that it never takes one.
                ByteBuffer w=r.beginWrite();check(w!=null,"writer stalled behind a lease");
                w.putInt(0,-1);r.abortWrite();
                check(old.pixels().getInt(0)==3,"writer overwrote historical reader");
                check(cur.pixels().getInt(0)==7,"writer overwrote current reader");
                old.close();old.close();
                try{old.pixels();throw new AssertionError("closed pixels accessible");}catch(IllegalStateException expected){}
                publish(r,11,1_550_000_000L);
            }
            check(cur.pixels().getInt(0)==7,"current overwritten");
        }
        ByteBuffer b=r.beginWrite();check(b!=null,"write after leases");
        r.abortWrite();check(r.beginWrite()!=null,"aborted writer leaked lock");r.abortWrite();
        FrameRing scarce=new FrameRing(16);
        publish(scarce,0,1_000_000_000L);a=publish(scarce,1,1_150_000_000L);
        try(FrameRing.Lease cur=scarce.lease(a,1)) {
            check(cur.previous(200_000_000L,25_000_000L,0)==null,"accepted 150 ms raw pair");
            cur.close();
            try{cur.previous(200_000_000L,25_000_000L,0);throw new AssertionError("closed query");}catch(IllegalStateException expected){}
        }
    }
    static void contexts() {
        TemporalPairContext c=new TemporalPairContext();Object src=new Object();float[] warp={1,2};
        check(c.observe(src,1,100,1,warp),"initial context");
        check(!c.observe(src,1,200,2,warp),"stable matrix reset");
        warp[0]=3;check(c.observe(src,1,300,3,warp),"new warp kept old preparations");
        check(c.notBeforeNs()==100,"warp unnecessarily forbade rewarping raw pixels");
        check(c.observe(src,2,400,4,warp)&&c.notBeforeNs()==400,"epoch boundary");
        check(c.observe(src,2,350,5,warp)&&c.notBeforeNs()==350&&c.notBeforeSequence()==5,"clock rollback");
        check(c.observe(src,2,350,6,warp),"duplicate capture accepted");
        check(c.observe(new Object(),2,450,7,warp)&&c.notBeforeNs()==450,"source replacement");
    }
    static void overlappingClockReset() {
        FrameRing r=new FrameRing(16,false);long a=0;
        for(int i=0;i<8;i++)publish(r,i,1_000_000_000L+i*50_000_000L);
        // Timestamp regresses, and the new camera timeline omits 1.25 s. The
        // still-retained old epoch has exactly that timestamp in slot 5.
        publish(r,8,1_200_000_000L);
        publish(r,9,1_300_000_000L);
        publish(r,10,1_350_000_000L);
        publish(r,11,1_400_000_000L);
        a=publish(r,12,1_450_000_000L);
        try(FrameRing.Lease cur=r.lease(a,12)) {
            try(FrameRing.Lease unsafe=cur.previous(200_000_000L,25_000_000L,1_200_000_000L)) {
                check(unsafe!=null&&unsafe.frameId==5,"clock-collision fixture");
            }
            check(cur.previous(200_000_000L,25_000_000L,1_200_000_000L,9)==null,
                    "reused a pre-reset image with overlapping timestamp");
        }
    }
    static void history() {
        IdentityHashMap<float[],Boolean> returned=new IdentityHashMap<>();
        TemporalPairHistory h=new TemporalPairHistory(f->{
            check(returned.put(f.narrow,true)==null,"narrow recycled twice");
            check(returned.put(f.wide,true)==null,"wide recycled twice");
        });
        h.put(image(850_000_000L,1,false),1_000_000_000L);
        check(h.previous(1_000_000_000L)==null,"accepted 150 ms prepared pair");
        h.put(image(750_000_000L,2,false),1_000_000_000L);
        check(h.previous(1_000_000_000L)==null,"accepted 250 ms prepared pair");
        h.put(image(800_000_000L,3,true),1_000_000_000L);
        check(h.previous(1_000_000_000L).narrow[0]==3,"out-of-order support lost");
        h.put(image(800_000_000L,4,true),1_000_000_000L);
        check(h.size()==3 && h.previous(1_000_000_000L).narrow[0]==3,"duplicate capture replaced owner");
        h.clear();check(h.size()==0 && returned.size()==8,"clear ownership");
        for(int i=0;i<100;i++)h.put(image(1_000_000_000L+i,10+i,false),1_000_000_100L);
        check(h.size()==TemporalPairHistory.MAX_FRAMES,"unbounded cache");
        h.trim(2_000_000_000L);check(h.size()==0,"stale image retained");
    }
    static void concurrentLeases() throws Exception {
        FrameRing r=new FrameRing(16,false);
        java.util.concurrent.atomic.AtomicLong published=new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean done=new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Throwable> error=new java.util.concurrent.atomic.AtomicReference<>();
        Thread writer=new Thread(()->{
            try {
                for(int i=0;i<10000;i++) {
                    ByteBuffer b;
                    while((b=r.beginWrite())==null) {if(done.get())return;Thread.yield();}
                    b.putInt(0,i);b.putInt(4,~i);
                    long a=r.writingAddress();r.endWrite(i,1_000_000_000L+i*50_000_000L);
                    published.set(a);Thread.yield();
                }
            }catch(Throwable t){error.set(t);}finally{done.set(true);}
        });
        writer.start();int samples=0,previous=0;
        long deadline=System.nanoTime()+5_000_000_000L;
        try {
            while(!done.get() && System.nanoTime()<deadline) {
                try(FrameRing.Lease cur=r.lease(published.get(),-1)) {
                    if(cur==null)continue;
                    check(cur.pixels().getInt(0)==cur.frameId&&cur.pixels().getInt(4)==~cur.frameId,"torn current pixels");
                    try(FrameRing.Lease old=cur.previous(200_000_000L,25_000_000L,0,0)) {
                        if(old!=null) {
                            check(old.pixels().getInt(0)==old.frameId&&old.pixels().getInt(4)==~old.frameId,"torn old pixels");
                            check(cur.frameId-old.frameId==4,"concurrent previous identity");previous++;
                        }
                    }
                    samples++;
                }
            }
        } finally {done.set(true);writer.join(2000);}
        check(!writer.isAlive()&&error.get()==null&&samples>0&&previous>0,"concurrent progress/lock leak");
        System.out.println("concurrent: consistent_current="+samples+" consistent_previous="+previous);
    }
    static void cadenceRecovery() {
        FrameRing ring=new FrameRing(16);FrameCadence cadence=new FrameCadence();
        TemporalPairContext context=new TemporalPairContext();
        TemporalPairHistory h=new TemporalPairHistory(f->{});
        int admitted=0,paired=0,recovered=0,reused=0,missing=0;long period=50_489_750L;
        for(int i=0;i<2400;i++) {
            long t=1_000_000_000L+i*period;long addr=publish(ring,i,t);
            if(cadence.skip(t,12))continue;admitted++;
            try(FrameRing.Lease cur=ring.lease(addr,i)) {
                if(context.observe(cur.source(),1,t,cur.sequence,new float[]{1}))h.clear();
                h.trim(t);
                if(h.previous(t)==null) {
                    try(FrameRing.Lease old=cur.previous(TemporalPairHistory.GAP_NS,
                            TemporalPairHistory.TOLERANCE_NS,context.notBeforeNs(),context.notBeforeSequence())) {
                        if(old==null){missing++;continue;}
                        h.put(image(old.captureNs,old.pixels().getInt(0),true),t);recovered++;
                    }
                } else reused++;
                TemporalPairHistory.Frame old=h.previous(t);
                check(old!=null && t-old.captureNs==4*period,"wrong image baseline at cap12");
                check(old.narrow[0]==i-4 && old.wide[0]==i-4,"wrong image identity");
                h.put(image(t,i,false),t);paired++;
            }
        }
        check(paired>1400 && missing<=3 && recovered>0 && reused>0,"recovery coverage");
        System.out.println("cadence12: admitted="+admitted+" paired="+paired+" warmup_misses="+missing
                +" extra_two_crop_preparations="+recovered+" cached="+reused+" period_ns="+period);
    }
    public static void main(String[] args) throws Exception {
        leases();contexts();overlappingClockReset();history();concurrentLeases();cadenceRecovery();
        System.out.println("PASS: timing, real buffer leases, source/epoch/warp/clock guards, bounded recycling");
    }
}
