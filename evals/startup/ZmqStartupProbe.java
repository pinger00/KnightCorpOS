import messaging.*;
import org.zeromq.ZMQ;
import org.zeromq.ZMQException;
import java.util.*;
import java.util.concurrent.*;

/** Only process-owned sockets at OS-allocated loopback ports. No PREX ports,
 * publishers, Android, USB or services are accessed. */
public final class ZmqStartupProbe {
    static final class Holder implements AutoCloseable {
        final CountDownLatch ready=new CountDownLatch(1),release=new CountDownLatch(1);
        final ZMQ.Context context=ZMQ.context(1);
        volatile String endpoint;volatile Throwable error;
        final Thread thread=new Thread(()->{
            ZMQ.Socket socket=null;
            try {socket=context.socket(ZMQ.PUB);socket.setLinger(0);
                endpoint=socket.bindToSystemRandomPort("tcp://127.0.0.1");ready.countDown();release.await();
            }catch(Throwable t){error=t;ready.countDown();}finally{if(socket!=null)socket.close();}
        });
        Holder()throws Exception{thread.start();if(!ready.await(2,TimeUnit.SECONDS)||error!=null)throw new AssertionError(error);}
        int port(){return Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':')+1));}
        public void close()throws Exception{release.countDown();thread.join(2000);if(thread.isAlive())throw new AssertionError("holder stuck");context.term();}
    }
    static void topic(String name,int port){Service s=new Service();s.port=port;ZMQPubHandler.portMap.services.put(name,s);}
    public static void main(String[] args)throws Exception {
        try {
            try(Holder h=new Holder()) {
                topic("probe_release",h.port());ZMQPubHandler p=new ZMQPubHandler();
                Thread release=new Thread(()->{try{Thread.sleep(250);h.release.countDown();}catch(InterruptedException e){throw new AssertionError(e);}});release.start();
                long begin=System.nanoTime();p.createPublisher("probe_release");long ms=(System.nanoTime()-begin)/1000000;
                release.join();if(ms<100||ms>2000)throw new AssertionError("retry timing "+ms);
                p.releaseAll();System.out.println("PASS released_port_retry_ms="+ms);
            }
            try(Holder h=new Holder();Holder free=new Holder()) {
                int freePort=free.port();free.release.countDown();free.thread.join(2000);
                topic("probe_first",freePort);topic("probe_busy",h.port());
                ZMQPubHandler p=new ZMQPubHandler();long begin=System.nanoTime();boolean timedOut=false;
                try{p.createPublishers(Arrays.asList("probe_first","probe_busy"));}catch(ZMQException e){timedOut=e.getErrorCode()==98;}
                long ms=(System.nanoTime()-begin)/1000000;
                if(!timedOut||ms<2800||ms>5000)throw new AssertionError("timeout contract "+ms);
                boolean leaked=p.sockets.containsKey("probe_first");
                System.out.println("timeout_ms="+ms+" partial_publisher_left_open="+leaked);
                p.releaseAll();
                if(args.length>0&&args[0].equals("require-clean")&&leaked)throw new AssertionError("partial batch left bound");
            }
        } finally {ZMQPubHandler.context.term();}
    }
}
