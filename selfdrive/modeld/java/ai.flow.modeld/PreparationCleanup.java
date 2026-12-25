package ai.flow.modeld;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CancellationException;

/** On an abandoned preparation, pixels must stay leased until the actual reader finishes.
 * These futures are private to preparation and must not be cancelled: cancellation is not a join. */
public final class PreparationCleanup {
 public static void awaitReader(Future<?> reader) {
  if(reader==null)return;
  boolean interrupted=false;
  try {
   while(true) {
    try { reader.get();return; }
    catch(InterruptedException e){interrupted=true;}
    catch(ExecutionException e){return;} // the worker finished exceptionally
    catch(CancellationException e){throw new IllegalStateException("reader cancellation cannot release pixels",e);}
   }
  } finally { if(interrupted)Thread.currentThread().interrupt(); }
 }
}
