import ai.flow.modeld.PublishedVisionSnapshot;
import ai.flow.modeld.PublishedVisionSnapshot.Token;
import ai.flow.modeld.PublishedVisionSnapshot.Ticket;

/** PC-only ownership, input context, monotonic clock and cancellation checks.
 * Independent scenarios use independent stores; no fixture rewinds its live clock.
 */
public class VisionSnapshotTest {
    private static int assertions;
    private static final long BUDGET = 500;
    private static void check(boolean yes) {
        assertions++;
        if (!yes) throw new AssertionError("assertion " + assertions);
    }
    private static PublishedVisionSnapshot fresh() {
        PublishedVisionSnapshot s = new PublishedVisionSnapshot("test");
        s.activate(100, 1, 2); return s;
    }
    private static Token begin(PublishedVisionSnapshot s, int f, long c, long observed) {
        return s.begin(f, c, observed, false, 1, 2);
    }
    private static boolean record(PublishedVisionSnapshot s, Token t, float[] raw, long now) {
        return s.record(t, raw, t.observedNs + 1, t.observedNs + 2, () -> now, BUDGET);
    }
    private static float[] data() {
        float[] out = new float[1576];
        for (int i = 0; i < out.length; i++) out[i] = i / 123.0f;
        out[0] = -0.0f; return out;
    }
    private static Ticket seeded(PublishedVisionSnapshot s) {
        check(record(s, begin(s, 8, 90000, 101), data(), 104));
        return s.latest(104, BUDGET);
    }
    public static void main(String[] args) {
        PublishedVisionSnapshot inactive = new PublishedVisionSnapshot("inactive");
        check(inactive.begin(0, 10, 100, false, 1, 2) == null);
        PublishedVisionSnapshot s = fresh();
        check(s.begin(-1, 1, 100, false, 1, 2) == null);
        check(s.begin(1, -1, 100, false, 1, 2) == null);
        check(s.begin(1, 1000, 99, false, 1, 2) == null);
        // The caller's prepared input changed but activate
        // was forgotten. Neither new generation nor new geometry may inherit old context.
        check(s.begin(1, 1000, 101, false, 2, 2) == null);
        check(s.begin(1, 1000, 101, false, 1, 3) == null);
        check(s.begin(1, 1000, 101, false, 0, 2) == null);
        check(s.begin(1, 1000, 101, false, -1, 2) == null);
        float[] raw = data();
        Token t = s.begin(8, 90000, 101, true, 1, 2);
        check(record(s, t, raw, 104));
        Ticket first = s.latest(104, BUDGET);
        check(first != null && first.generation == 1 && first.cameraContext == 2 && first.wideReal);
        check(first.publishedNs == 104 && first.observedNs == 101 && first.captureNs == 90000);
        float expected = raw[99]; raw[99] = 999;
        check(first.copyValues()[99] == expected);
        float[] leaked = first.copyValues(); leaked[99] = -333;
        check(first.copyValues()[99] == expected);
        check(Float.floatToRawIntBits(first.copyValues()[0]) == 0x80000000);
        String encoded = s.json(first, () -> 104, BUDGET);
        check(encoded.contains("\"observed_ns\":101") && encoded.contains("\"published_ns\":104"));
        check(encoded.contains("\"wide_input\":\"real\"") && encoded.contains("\"control_ready\":false"));
        check(!record(s, t, data(), 105));
        check(!record(s, begin(s, 9, 89000, 110), data(), 113));
        check(!record(s, begin(s, 9, 91000, 100), data(), 113));
        Token next = begin(s, 9, 91000, 110);
        check(!record(s, next, new float[1575], 113));
        float[] bad = data(); bad[1575] = Float.NaN;
        check(!record(s, next, bad, 113));
        bad[1575] = Float.POSITIVE_INFINITY;
        check(!record(s, next, bad, 113));
        check(!s.record(next, data(), 109, 112, () -> 113, BUDGET));
        check(!s.record(next, data(), 111, 110, () -> 113, BUDGET));
        check(!s.record(next, data(), 111, 115, () -> 113, BUDGET));
        int[] times = {0};
        check(s.record(next, data(), 111, 112, () -> ++times[0] == 1 ? 113 : 120, BUDGET));
        Ticket second = s.latest(120, BUDGET);
        check(second.sequence == first.sequence + 1 && second.publishedNs == 120 && !second.wideReal);
        check(s.json(first, () -> 120, BUDGET) == null);
        Token inFlight = begin(s, 10, 92000, 125);
        s.pause();
        check(s.latest(126, BUDGET) == null && s.json(second, () -> 126, BUDGET) == null);
        check(!record(s, inFlight, data(), 128));
        s.activate(130, 2, 3);
        check(!record(s, inFlight, data(), 133));
        check(s.begin(11, 10, 131, false, 1, 2) == null);
        Token newContext = s.begin(11, 10, 131, false, 2, 3);
        check(record(s, newContext, data(), 134));
        Ticket third = s.latest(134, BUDGET);
        check(third.sequence > second.sequence && third.generation == 2 && third.cameraContext == 3);
        int[] reads = {0}; final PublishedVisionSnapshot owner = s;
        check(s.json(third, () -> { if (++reads[0] == 2) owner.pause(); return 135; }, BUDGET) == null);
        PublishedVisionSnapshot other = fresh();
        check(!record(other, newContext, data(), 134));
        // Boundaries and expiration; this is not an earlier time on the live s above.
        PublishedVisionSnapshot expiry = fresh(); Ticket expiring = seeded(expiry);
        check(expiry.latest(601, BUDGET) == expiring && expiry.latest(602, BUDGET) == null);
        check(expiry.json(expiring, () -> 602, BUDGET) == null);
        PublishedVisionSnapshot copyExpiry = fresh(); Token pending = begin(copyExpiry, 1, 1000, 101);
        reads[0] = 0;
        check(!copyExpiry.record(pending, data(), 102, 103,
                () -> ++reads[0] == 1 ? 104 : 602, BUDGET));
        PublishedVisionSnapshot pausedCopy = fresh(); Token pausedToken = begin(pausedCopy, 1, 1000, 101);
        reads[0] = 0;
        check(!pausedCopy.record(pausedToken, data(), 102, 103, () -> {
            if (++reads[0] == 2) pausedCopy.pause(); return 104;
        }, BUDGET));
        check(pausedCopy.latest(104, BUDGET) == null);
        PublishedVisionSnapshot encodingExpiry = fresh(); Ticket last = seeded(encodingExpiry); reads[0] = 0;
        check(encodingExpiry.json(last, () -> ++reads[0] == 1 ? 104 : 602, BUDGET) == null);
        // Every API observes the SAME monotonic source clock. latest can no
        // longer hide a rollback after a successful earlier read or json call.
        PublishedVisionSnapshot rollbackLatest = fresh(); Ticket retained = seeded(rollbackLatest);
        check(rollbackLatest.latest(120, BUDGET) == retained);
        check(rollbackLatest.latest(119, BUDGET) == null);
        check(rollbackLatest.latest(200, BUDGET) == null);
        check(rollbackLatest.begin(2, 90001, 121, false, 1, 2) == null);
        try { rollbackLatest.activate(201, 2, 3); throw new AssertionError(); }
        catch (IllegalStateException expectedError) { assertions++; }
        check(rollbackLatest.json(retained, () -> { throw new AssertionError("closed must not read clock"); }, BUDGET) == null);
        PublishedVisionSnapshot jsonRollback = fresh(); Ticket jsonTicket = seeded(jsonRollback); reads[0] = 0;
        check(jsonRollback.json(jsonTicket, () -> ++reads[0] == 1 ? 130 : 125, BUDGET) == null);
        check(jsonRollback.latest(140, BUDGET) == null);
        PublishedVisionSnapshot copyRollback = fresh(); Token rollbackToken = begin(copyRollback, 1, 1, 101); reads[0] = 0;
        check(!copyRollback.record(rollbackToken, data(), 102, 103, () -> ++reads[0] == 1 ? 120 : 113, BUDGET));
        check(copyRollback.latest(140, BUDGET) == null);
        PublishedVisionSnapshot brokenClock = fresh(); Ticket brokenTicket = seeded(brokenClock);
        try { brokenClock.json(brokenTicket, () -> { throw new IllegalStateException("clock failed"); }, BUDGET); throw new AssertionError(); }
        catch (IllegalStateException expectedError) { assertions++; }
        check(brokenClock.latest(200, BUDGET) == null);
        PublishedVisionSnapshot negativeClock = fresh(); seeded(negativeClock);
        check(negativeClock.latest(-1, BUDGET) == null && negativeClock.latest(200, BUDGET) == null);
        try { new PublishedVisionSnapshot("bad\"session"); throw new AssertionError(); }
        catch (IllegalArgumentException expectedError) { assertions++; }
        System.out.println("PASS Java snapshot assertions=" + assertions);
    }
}
