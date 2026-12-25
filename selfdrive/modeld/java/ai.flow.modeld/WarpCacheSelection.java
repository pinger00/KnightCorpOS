package ai.flow.modeld;

/** Independent experimental selection; unknown camera roles always use the original path. */
final class WarpCacheSelection {
    static boolean enabled(String camera, boolean both, boolean main, boolean wide) {
        if ("main".equals(camera)) return both || main;
        if ("wide".equals(camera)) return both || wide;
        return false;
    }
}
