package ai.flow.common;

import java.util.Map;

/** Explicit one-shot diagnostic sequence. Never starts a controller/actuator.
 * A paused sequence has NO worker or extra observer. Only Continue starts one.
 */
public final class PreflightChecks {
    private PreflightChecks() {}
    public interface Cancellation { boolean requested(); }
    public interface Factory { Backend create() throws Exception; }
    public interface Backend {
        Result capture(int step,Cancellation cancellation) throws Exception;
        void save(int step,int attempt,Result result) throws Exception;
        boolean detach() throws Exception;
        String finish(String phase,int completed,String reason) throws Exception;
        void cancel();
    }
    public static final class Result {
        public final boolean sufficient; public final String detail; public final Map<String,Object> data;
        public Result(boolean enough,String detail,Map<String,Object> data){this.sufficient=enough;this.detail=detail;this.data=data;}
    }
    public static final class View {
        public final String phase,detail,report;
        public final int step,completed;
        public final boolean busy;
        private View(String p,String d,String r,int step,int completed,boolean busy){phase=p;detail=d;report=r;this.step=step;this.completed=completed;this.busy=busy;}
    }
    private static Factory factory;
    private static Session current;
    private static volatile View view=new View("idle","Pulsa Iniciar para recoger los datos previos.","",1,0,false);
    private static final class Session {
        volatile Backend backend; int index,attempt; volatile boolean cancel,automatic;
        Session(boolean automatic){this.automatic=automatic;}
    }
    public static synchronized void install(Factory f){if(!view.busy)factory=f;}
    public static View view(){return view;}
    public static synchronized boolean start(boolean automatic){
        if(view.busy||factory==null)return false;
        current=new Session(automatic);view=new View("idle","Nueva captura","",1,0,false);launch(current);return true;
    }
    public static synchronized boolean resume(boolean automatic){
        if(view.busy||current==null||!view.phase.equals("paused"))return false;
        current.automatic=automatic;launch(current);return true;
    }
    public static synchronized void cancel(){
        if(current==null)return;current.cancel=true;
        if(current.backend!=null)current.backend.cancel();
        if(!view.busy&&!view.phase.equals("complete")&&!view.phase.equals("cancelled"))launch(current);
    }
    private static void launch(Session s){
        view=new View("running","Recogiendo datos. No se envían órdenes al coche.",view.report,s.index+1,s.index,true);
        Thread t=new Thread(()->run(s),"prex-preflight-once");t.setDaemon(true);t.start();
    }
    private static void run(Session s){
        String phase="error",detail="Captura interrumpida",report=view.report;boolean detached=false;
        try{
            if(s.backend==null)s.backend=factory.create();
            while(s.index<3){
                if(s.cancel){phase="cancelled";detail="Captura cancelada.";break;}
                int step=s.index+1;
                view=new View("running","Prueba "+step+" de 3: recogiendo datos",report,step,s.index,true);
                Result result=s.backend.capture(step,()->s.cancel);
                s.backend.save(step,++s.attempt,result);
                if(s.cancel){phase="cancelled";detail="Captura cancelada.";break;}
                if(!result.sufficient){phase="paused";detail=result.detail;break;}
                s.index++;
                if(s.index==3){phase="complete";detail="Datos recogidos. Captura adicional terminada; el registro normal continúa.";break;}
                if(!s.automatic){phase="paused";detail="Prueba "+step+" guardada. Pulsa Continuar para la siguiente.";break;}
            }
        }catch(Exception failure){phase=s.cancel?"cancelled":"error";detail=s.cancel?"Captura cancelada.":"No se completó la captura: "+failure.getClass().getSimpleName()+": "+failure.getMessage();}
        finally{
            try{
                if(s.backend!=null){detached=s.backend.detach();report=s.backend.finish(phase,s.index,detail);}
                else detached=true;
            }catch(Exception closeFailure){phase="error";detail="No se confirmó el cierre: "+closeFailure.getMessage();}
            if(!detached){phase="error";detail="No se ha confirmado el cierre de la captura. No continúes el ensayo.";}
            synchronized(PreflightChecks.class){if(current==s)view=new View(phase,detail,report,Math.min(3,s.index+1),s.index,!detached);}
        }
    }
}
