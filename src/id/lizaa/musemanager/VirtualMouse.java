package id.lizaa.musemanager;

/**
 * Logika murni mouse virtual (v3.7): posisi kursor, klasifikasi gestur
 * tap/drag/long-press, strip scroll. Tanpa Android API supaya bisa dites
 * di JVM biasa (lihat ProxyParserTest).
 */
public final class VirtualMouse {
    /** Kursor bergerak lebih jauh dari jari, kayak trackpad laptop. */
    public static final float GAIN = 1.5f;
    /** Geser jari di bawah ini (px) masih dianggap tap, bukan drag. */
    public static final float TAP_SLOP_PX = 24f;
    /** Tap lebih lama dari ini bukan klik biasa. */
    public static final long TAP_MAX_MS = 300;
    /** Tahan selama ini (tanpa geser jauh) = long click / klik kanan. */
    public static final long LONG_PRESS_MS = 550;
    /** Lebar strip scroll di tepi kanan layar (px, dihitung pemanggil dari dp). */
    public static final float SCROLL_STRIP_DP = 28f;
    /** Kursor sembunyi setelah diam selama ini. */
    public static final long CURSOR_IDLE_MS = 3000;

    public enum Gesture { TAP, DRAG, LONG_PRESS, NONE }

    private VirtualMouse() {}

    public static float clamp(float v, float min, float max) {
        if (max < min) return min;
        return Math.max(min, Math.min(max, v));
    }

    /** Posisi kursor baru setelah jari bergeser (dx, dy), diklem ke layar. */
    public static float[] moveCursor(float cx, float cy, float dx, float dy,
                                     float width, float height) {
        return new float[]{
                clamp(cx + dx * GAIN, 0f, Math.max(0f, width - 1f)),
                clamp(cy + dy * GAIN, 0f, Math.max(0f, height - 1f))};
    }

    public static float distance(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    /**
     * Klasifikasi gestur satu jari dari durasi + jarak geser maksimum.
     * Drag menang atas long-press: jari yang sudah jalan jauh tidak
     * pernah jadi klik, seberapa lama pun ditahan.
     */
    public static Gesture classify(long durationMs, float maxDistancePx) {
        if (maxDistancePx > TAP_SLOP_PX) return Gesture.DRAG;
        if (durationMs >= LONG_PRESS_MS) return Gesture.LONG_PRESS;
        if (durationMs <= TAP_MAX_MS) return Gesture.TAP;
        return Gesture.NONE; // tahan tanggung: bukan klik, bukan long-press
    }

    /** Sentuhan mulai di strip tepi kanan = mode scroll, bukan gerak kursor. */
    public static boolean inScrollStrip(float x, float width, float stripPx) {
        return width > 0 && stripPx > 0 && x >= width - stripPx;
    }

    /** Faktor zoom pinch diklem supaya satu gestur tidak melompat liar. */
    public static float clampZoomFactor(float factor) {
        if (Float.isNaN(factor) || factor <= 0f) return 1f;
        return clamp(factor, 0.5f, 2f);
    }

    public static boolean cursorIdle(long lastMoveMs, long nowMs) {
        return nowMs - lastMoveMs >= CURSOR_IDLE_MS;
    }
}
