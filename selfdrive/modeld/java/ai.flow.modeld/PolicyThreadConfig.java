package ai.flow.modeld;

import java.io.BufferedReader;
import java.io.FileReader;

/** Experimental coordinator priority; never changes scheduling class, clocks, or core affinity. */
final class PolicyThreadConfig {
    static int priority(boolean low, boolean sameAsPreparation) {
        if (low == sameAsPreparation) return Thread.NORM_PRIORITY;
        return low ? Thread.MIN_PRIORITY : Thread.MAX_PRIORITY;
    }
    static String kernelJson(String stat) {
        try {
            int open=stat.indexOf('('), close=stat.lastIndexOf(')');
            if (open<1 || close<=open) return "{\"available\":false}";
            long tid=Long.parseLong(stat.substring(0,open).trim());
            String[] fields=stat.substring(close+1).trim().split("\\s+");
            if (fields.length<17 || tid<=0) return "{\"available\":false}";
            int nice=Integer.parseInt(fields[16]);
            if (nice < -20 || nice > 19) return "{\"available\":false}";
            return "{\"available\":true,\"tid\":"+tid+",\"nice\":"+nice+"}";
        } catch (RuntimeException e) { return "{\"available\":false}"; }
    }
    static String currentKernelJson() {
        try (BufferedReader reader=new BufferedReader(new FileReader("/proc/thread-self/stat"))) {
            return kernelJson(reader.readLine());
        } catch (Exception e) { return "{\"available\":false}"; }
    }
}
