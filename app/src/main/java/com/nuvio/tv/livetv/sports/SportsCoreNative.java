package com.nuvio.tv.livetv.sports;

import androidx.annotation.Keep;

/**
 * Defensive JNI wrapper for {@code native/sports-core} (flat-arena EPG index + dense
 * Aho-Corasick matcher). Callers should keep a single owner per instance and call {@link #close()}.
 */
@Keep
final class SportsCoreNative {
    private static final boolean LOADED = load();

    private SportsCoreNative() {}

    private static boolean load() {
        try { System.loadLibrary("nuviosportscore"); return true; }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    static boolean available() { return LOADED; }

    static EpgIndex createEpg(int channelHint, int programHint, int stringBytesHint) {
        if (!LOADED) return null;
        long handle = nativeCreateEpg(channelHint, programHint, stringBytesHint);
        return handle == 0L ? null : new EpgIndex(handle);
    }

    static EpgIndex loadEpg(String path) {
        if (!LOADED || path == null || path.isEmpty()) return null;
        long handle = nativeLoadEpg(path);
        return handle == 0L ? null : new EpgIndex(handle);
    }

    static Matcher createMatcher(String[] terms) {
        if (!LOADED || terms == null || terms.length == 0) return null;
        long handle = nativeCreateMatcher(terms);
        return handle == 0L ? null : new Matcher(handle);
    }

    static final class EpgIndex implements AutoCloseable {
        private long handle;

        private EpgIndex(long handle) { this.handle = handle; }

        synchronized int addChannel(String key, String name) {
            if (handle == 0L || key == null || name == null) return -1;
            return nativeAddChannel(handle, key, name);
        }

        synchronized int addProgram(int channelIdx, long startMs, long stopMs, String title, String desc) {
            if (handle == 0L || title == null || desc == null) return -1;
            return nativeAddProgram(handle, channelIdx, startMs, stopMs, title, desc);
        }

        synchronized int finalizeIndex() {
            return handle == 0L ? -1 : nativeFinalizeEpg(handle);
        }

        synchronized int save(String path) {
            if (handle == 0L || path == null || path.isEmpty()) return -1;
            return nativeSaveEpg(handle, path);
        }

        synchronized int[] queryWindow(long fromMs, long toMs, int maxOut) {
            if (handle == 0L) return null;
            return nativeQueryWindow(handle, fromMs, toMs, maxOut);
        }

        synchronized int[] scanWindow(Matcher matcher, long fromMs, long toMs, int maxOut) {
            if (handle == 0L || matcher == null) return null;
            synchronized (matcher) {
                if (matcher.handle == 0L) return null;
                return nativeScanWindow(handle, matcher.handle, fromMs, toMs, maxOut);
            }
        }

        @Override public synchronized void close() {
            long closing = handle;
            handle = 0L;
            if (closing != 0L) nativeDestroyEpg(closing);
        }
    }

    static final class Matcher implements AutoCloseable {
        private long handle;

        private Matcher(long handle) { this.handle = handle; }

        @Override public synchronized void close() {
            long closing = handle;
            handle = 0L;
            if (closing != 0L) nativeDestroyMatcher(closing);
        }
    }

    private static native long nativeCreateEpg(int channelHint, int programHint, int stringBytesHint);
    private static native void nativeDestroyEpg(long handle);
    private static native int nativeAddChannel(long handle, String key, String name);
    private static native int nativeAddProgram(long handle, int channelIdx, long startMs, long stopMs, String title, String desc);
    private static native int nativeFinalizeEpg(long handle);
    private static native int[] nativeQueryWindow(long handle, long fromMs, long toMs, int maxOut);
    private static native int nativeSaveEpg(long handle, String path);
    private static native long nativeLoadEpg(String path);
    private static native long nativeCreateMatcher(String[] terms);
    private static native void nativeDestroyMatcher(long handle);
    private static native int[] nativeScanWindow(long epgHandle, long matcherHandle, long fromMs, long toMs, int maxOut);
}
