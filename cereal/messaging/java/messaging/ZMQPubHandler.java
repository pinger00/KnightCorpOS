package messaging;
//zmq

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zeromq.ZMQ;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ZMQPubHandler{

    public static final ZMQ.Context context = Factory.getContext();
    public static final PortMap portMap = Factory.getPortmap();
    public static Logger logger = LoggerFactory.getLogger(ZMQPubHandler.class);
    public Map<String, ZMQ.Socket> sockets = new HashMap<>();

    public ZMQPubHandler(){
    }

    public boolean createPublishers(List<String> topicList){
        // A camera publishes state and pixels as one startup operation. If the
        // second bind times out, keeping the first socket bound can poison the
        // next launch. Roll back only sockets created by this batch; preserve
        // an already existing publisher owned by the caller.
        java.util.Set<String> before=new java.util.HashSet<>(sockets.keySet());
        try {
            for (String topic : topicList) {
                if(!createPublisher(topic)){rollbackPublishers(before,null);return false;}
            }
            return true;
        } catch(RuntimeException failure) {
            rollbackPublishers(before,failure);
            throw failure;
        }
    }

    private void rollbackPublishers(java.util.Set<String> before,RuntimeException failure) {
        for(String topic:new java.util.ArrayList<>(sockets.keySet())) {
            if(before.contains(topic))continue;
            ZMQ.Socket socket=sockets.remove(topic);
            try{socket.close();}catch(RuntimeException closeError){
                if(failure!=null)failure.addSuppressed(closeError);
                else logger.warn("Failed to close rolled-back publisher {}",topic,closeError);
            }
        }
    }

    public boolean createPublisher(String topic){
        ZMQ.Socket pub;
        int port = portMap.services.get(topic).port;
        pub = context.socket(ZMQ.PUB);
        // Relaunched while the previous process still holds the socket, bind throws «Address already in use». Wait
        // for it to go, up to 3 s, then fail.
        String path = Utils.getSocketPath(Integer.toString(port));
        for (int attempt = 0; ; attempt++) {
            try { pub.bind(path); break; }
            catch (org.zeromq.ZMQException e) {
                if (e.getErrorCode() != 98 || attempt >= 30) { pub.close(); throw e; }
                logger.warn("Publisher {} busy, retrying", topic);
                try { Thread.sleep(100); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); pub.close(); throw e; }
            }
        }
        this.sockets.put(topic, pub);
        logger.debug("Publisher created: {}", topic);
        return true;
    }

    public void releasePublishers(List<String> topicList){
        for (String topic : topicList){
            this.sockets.get(topic).close();
        }
    }

    public void releaseAll(){
        for(String topic : this.sockets.keySet()) {
            this.sockets.get(topic).close();
        }
    }

    public void publish(Map<String, byte[]> data){
        for(String topic : data.keySet()) {
            this.sockets.get(topic).send(data.get(topic), 0);
        }
    }

    public void publishBuffer(String topic, ByteBuffer data){
        data.rewind();
        this.sockets.get(topic).sendByteBuffer(data, 0);
    }

    public void publish(String topic, byte[] data){
        this.sockets.get(topic).send(data, 0);
    }
}
