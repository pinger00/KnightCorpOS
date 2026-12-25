import ai.flow.modeld.PublishedVisionSnapshot;
import java.io.*;
import java.nio.*;
import java.nio.file.*;

/** PC fixture: raw frames real; session/frame/host stages are EXPLICIT FIXTURES.
 * stdin: capture_ns generation frame_id wide_0_or_1 followed by raw float32 bits
 * as hexadecimal uint32 integers. stdout: one strict snapshot JSON per frame.
 */
public class VisionRoundTrip {
    public static void main(String[] args) throws Exception {
        PublishedVisionSnapshot store = new PublishedVisionSnapshot("offline_fixture");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(System.out));
        long previousGeneration = -1, previousCapture = -1, observed = 100_000_000L;
        String line;
        while ((line = in.readLine()) != null) {
            String[] fields = line.split(" ");
            if (fields.length != 1580) throw new IllegalArgumentException("fixture fields");
            long capture = Long.parseLong(fields[0]), generation = Long.parseLong(fields[1]);
            int frame = Integer.parseInt(fields[2]); boolean wide = fields[3].equals("1");
            if (generation != previousGeneration || capture <= previousCapture)
                store.activate(observed, generation, generation);
            previousGeneration = generation; previousCapture = capture;
            float[] raw = new float[1576];
            for (int i = 0; i < raw.length; i++)
                raw[i] = Float.intBitsToFloat((int) Long.parseLong(fields[i + 4], 16));
            final long obs = observed;
            if (!store.record(store.begin(frame, capture, obs, wide, generation, generation), raw,
                    obs + 1, obs + 2, () -> obs + 3, 500_000_000L))
                throw new AssertionError("fixture not recorded");
            String json = store.json(store.latest(obs + 4, 500_000_000L), () -> obs + 4, 500_000_000L);
            if (json == null) throw new AssertionError("fixture not encoded");
            out.write(json); out.newLine();
            observed += 10_000_000L;
        }
        out.flush();
    }
}
