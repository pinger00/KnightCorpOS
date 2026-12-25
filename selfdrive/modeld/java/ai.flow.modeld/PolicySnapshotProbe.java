package ai.flow.modeld;

/** Finite opt-in local diagnostic consumer. Never an actuator or transport.
 * Runs outside the policy worker; does not resume a paused model.
 */
public final class PolicySnapshotProbe implements Runnable {
    public interface Source {
        PublishedPolicySnapshot.Ticket latest();
        String json(PublishedPolicySnapshot.Ticket ticket);
        long lastOutputNs();
        boolean running();
        void stop();
    }
    public interface Output {
        void log(String json);
        void fixture(String session,String json)throws Exception;
    }
    public interface Sleeper {void sleep(long millis)throws InterruptedException;}
    private final Source source;
    private final Output output;
    private final java.util.function.LongSupplier clock;
    private final Sleeper sleeper;
    private final long durationNs;
    private final int serializeLimit;
    public PolicySnapshotProbe(Source source,Output output,java.util.function.LongSupplier clock,
            Sleeper sleeper,long durationNs,int serializeLimit){
        if(source==null||output==null||clock==null||sleeper==null||durationNs<=0||durationNs>90_000_000_000L
                ||serializeLimit<=0||serializeLimit>20)throw new IllegalArgumentException("finite probe");
        this.source=source;this.output=output;this.clock=clock;this.sleeper=sleeper;
        this.durationNs=durationNs;this.serializeLimit=serializeLimit;
    }
    public void run(){
        long start=clock.getAsLong(),lastSequence=-1,distinct=0,beforeOutput=0,reads=0,encoded=0,
            encodeTotal=0,encodeMax=0,encodeRejected=0,maxBytes=0;
        boolean fixtureWritten=false,stoppedByProbe=false,pauseVerified=false;
        String reason="duration";
        try{
            while(clock.getAsLong()-start<durationNs&&source.running()){
                PublishedPolicySnapshot.Ticket t=source.latest();reads++;
                if(t!=null&&t.sequence>lastSequence){
                    lastSequence=t.sequence;distinct++;
                    long outputAt=source.lastOutputNs(),readAt=clock.getAsLong();
                    if(outputAt>0&&outputAt<t.publishedNs&&readAt>=t.publishedNs)beforeOutput++;
                    if(encoded<serializeLimit){
                        long from=clock.getAsLong();String json=source.json(t);long elapsed=clock.getAsLong()-from;
                        if(json==null)encodeRejected++;
                        else{
                            if(elapsed<0||json.length()>100_000)throw new IllegalStateException("encoding clock/size");
                            encoded++;encodeTotal+=elapsed;encodeMax=Math.max(encodeMax,elapsed);maxBytes=Math.max(maxBytes,json.length());
                            output.log("{\"event\":\"sample\",\"sequence\":"+t.sequence+",\"frame_id\":"+t.frameId
                                +",\"generation\":"+t.generation+",\"camera_context\":"+t.cameraContext
                                +",\"capture_ns\":"+t.captureNs+",\"observed_ns\":"+t.observedNs
                                +",\"published_ns\":"+t.publishedNs+",\"read_ns\":"+readAt
                                +",\"last_output_ns\":"+outputAt+",\"encode_ns\":"+elapsed
                                +",\"json_chars\":"+json.length()+",\"control_ready\":false}");
                            if(!fixtureWritten){output.fixture(t.session,json);fixtureWritten=true;}
                        }
                    }
                }
                sleeper.sleep(10);
            }
            if(!source.running())reason="source_stopped";
            else{
                PublishedPolicySnapshot.Ticket held=source.latest();
                boolean readable=held!=null&&source.json(held)!=null;
                source.stop();stoppedByProbe=true;
                pauseVerified=readable&&source.latest()==null&&source.json(held)==null;
            }
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();reason="interrupted";}
        catch(Exception failure){reason="error_"+failure.getClass().getSimpleName();}
        finally{
            // A failed test also stops its workload, but it never resumes it.
            if(source.running()){source.stop();stoppedByProbe=true;}
            output.log("{\"event\":\"done\",\"reason\":\""+reason+"\",\"reads\":"+reads
                +",\"distinct\":"+distinct+",\"before_next_output_marker\":"+beforeOutput
                +",\"encoded\":"+encoded+",\"encode_total_ns\":"+encodeTotal+",\"encode_max_ns\":"+encodeMax
                +",\"encode_rejected\":"+encodeRejected+",\"max_json_chars\":"+maxBytes
                +",\"fixture_written\":"+fixtureWritten+",\"stopped_by_probe\":"+stoppedByProbe
                +",\"pause_verified\":"+pauseVerified+",\"control_ready\":false}");
        }
    }
}
