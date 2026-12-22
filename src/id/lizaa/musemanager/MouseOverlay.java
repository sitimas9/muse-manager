package id.lizaa.musemanager;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

/**
 * Overlay mouse virtual (v3.7) di atas WebView, gaya trackpad:
 * - geser satu jari  = kursor bergerak 1,5x jarak jari
 * - tap              = klik di posisi kursor
 * - tahan            = long click (klik kanan / menu konteks)
 * - strip tepi kanan = scroll halaman (geser vertikal)
 * - dua jari         = scroll (geser) + pinch zoom
 * Kursor sembunyi setelah 3 detik diam, muncul lagi saat digeser.
 * Overlay hanya hidup saat mode mouse nyala; mati = GONE, sentuhan
 * langsung ke WebView seperti biasa.
 */
public class MouseOverlay extends View {
    public interface Listener {
        void onCursorClick(float x, float y);
        void onCursorLongClick(float x, float y);
        /** dy positif = konten digeser ke bawah (scroll ke atas). */
        void onScrollBy(float x, float y, float dy);
        void onZoomBy(float factor);
    }

    private Listener listener; // diisi konstruktor; runnable di bawah membacanya belakangan
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());

    private float cursorX = -1f, cursorY = -1f;
    private boolean cursorVisible = true;
    private boolean showScrollHint = true;

    // Keadaan gestur satu jari.
    private float downX, downY, lastX, lastY, maxDist;
    private long downMs;
    private boolean scrolling;      // mulai di strip kanan
    private boolean longFired;
    // Keadaan dua jari.
    private boolean twoFinger;
    private float lastMidY, lastSpan;

    private final Runnable hideCursor = () -> {
        cursorVisible = false;
        invalidate();
    };
    private final Runnable fireLongPress = () -> {
        if (maxDist <= VirtualMouse.TAP_SLOP_PX && !scrolling && !twoFinger) {
            longFired = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            listener.onCursorLongClick(cursorX, cursorY);
        }
    };

    public MouseOverlay(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        fill.setColor(Color.WHITE);
        fill.setStyle(Paint.Style.FILL);
        stroke.setColor(Color.BLACK);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1.5f));
        stripPaint.setColor(Color.argb(155, 117, 166, 249));
        stripPaint.setStyle(Paint.Style.FILL);
        setVisibility(GONE);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setScrollHint(boolean show, int color) {
        showScrollHint = show;
        stripPaint.setColor((color & 0x00FFFFFF) | 0xBC000000);
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(hideCursor);
        handler.removeCallbacks(fireLongPress);
        scrolling = twoFinger = false;
        super.onDetachedFromWindow();
    }

    public void setMouseEnabled(boolean enabled) {
        scrolling = twoFinger = false;
        handler.removeCallbacks(fireLongPress);
        setVisibility(enabled ? VISIBLE : GONE);
        if (enabled) {
            if (cursorX < 0 && getWidth() > 0) { // mulai di tengah layar
                cursorX = getWidth() / 2f;
                cursorY = getHeight() / 2f;
            }
            showCursor();
        } else {
            handler.removeCallbacks(hideCursor);
            handler.removeCallbacks(fireLongPress);
        }
    }

    private void showCursor() {
        cursorVisible = true;
        handler.removeCallbacks(hideCursor);
        handler.postDelayed(hideCursor, VirtualMouse.CURSOR_IDLE_MS);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (cursorX < 0 && w > 0) {
            cursorX = w / 2f;
            cursorY = h / 2f;
        } else {
            cursorX = VirtualMouse.clamp(cursorX, 0f, Math.max(0f, w - 1f));
            cursorY = VirtualMouse.clamp(cursorY, 0f, Math.max(0f, h - 1f));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (showScrollHint && scrolling && !twoFinger) {
            float x = getWidth() - dp(6), mid = Math.max(dp(25), Math.min(getHeight()-dp(25),lastY));
            canvas.drawRoundRect(x-dp(2),mid-dp(22),x+dp(2),mid+dp(22),dp(2),dp(2),stripPaint);
        }
        if (!cursorVisible || cursorX < 0) return;
        // Panah kursor klasik, ujungnya di (cursorX, cursorY).
        float s = dp(11f);
        Path p = new Path();
        p.moveTo(cursorX, cursorY);
        p.lineTo(cursorX, cursorY + s * 2.1f);
        p.lineTo(cursorX + s * 0.62f, cursorY + s * 1.55f);
        p.lineTo(cursorX + s * 0.95f, cursorY + s * 2.35f);
        p.lineTo(cursorX + s * 1.35f, cursorY + s * 2.15f);
        p.lineTo(cursorX + s * 1.02f, cursorY + s * 1.38f);
        p.lineTo(cursorX + s * 1.65f, cursorY + s * 1.38f);
        p.close();
        canvas.drawPath(p, fill);
        canvas.drawPath(p, stroke);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downMs = e.getEventTime();
                maxDist = 0f;
                longFired = false;
                twoFinger = false;
                scrolling = VirtualMouse.inScrollStrip(
                        e.getX(), getWidth(), dp(VirtualMouse.SCROLL_STRIP_DP));
                showCursor();
                if (!scrolling) {
                    handler.removeCallbacks(fireLongPress);
                    handler.postDelayed(fireLongPress, VirtualMouse.LONG_PRESS_MS);
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                // Jari kedua turun: batalkan klik/long-press, masuk mode
                // scroll + pinch.
                twoFinger = true;
                scrolling = false;
                invalidate();
                handler.removeCallbacks(fireLongPress);
                lastMidY = midY(e);
                lastSpan = span(e);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (twoFinger && e.getPointerCount() >= 2) {
                    float mid = midY(e);
                    if (Math.abs(span(e) - lastSpan) < dp(3) && mid != lastMidY)
                        listener.onScrollBy(cursorX,cursorY,mid-lastMidY);
                    lastMidY = mid;
                    float sp = span(e);
                    if (lastSpan > 0 && sp > 0) {
                        float f = VirtualMouse.clampZoomFactor(sp / lastSpan);
                        if (Math.abs(f - 1f) > 0.01f) listener.onZoomBy(f);
                    }
                    lastSpan = sp;
                    showCursor();
                    return true;
                }
                float x = e.getX(), y = e.getY();
                maxDist = Math.max(maxDist,
                        VirtualMouse.distance(downX, downY, x, y));
                if (maxDist > VirtualMouse.TAP_SLOP_PX) {
                    handler.removeCallbacks(fireLongPress);
                }
                if (scrolling) {
                    if (y != lastY) listener.onScrollBy(cursorX,cursorY,y-lastY);
                } else if (maxDist > VirtualMouse.TAP_SLOP_PX) {
                    float[] pos = VirtualMouse.moveCursor(
                            cursorX, cursorY, x - lastX, y - lastY,
                            getWidth(), getHeight());
                    cursorX = pos[0];
                    cursorY = pos[1];
                }
                lastX = x;
                lastY = y;
                showCursor();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                // Satu jari terangkat dari mode dua jari: jangan klik.
                lastX = e.getX(e.getActionIndex() == 0 ? 1 : 0);
                lastY = e.getY(e.getActionIndex() == 0 ? 1 : 0);
                downX = lastX;
                downY = lastY;
                maxDist = VirtualMouse.TAP_SLOP_PX + 1; // cegah tap palsu
                return true;
            }
            case MotionEvent.ACTION_UP: {
                handler.removeCallbacks(fireLongPress);
                long dur = e.getEventTime() - downMs;
                if (!twoFinger && !scrolling && !longFired) {
                    VirtualMouse.Gesture g = VirtualMouse.classify(dur, maxDist);
                    if (g == VirtualMouse.Gesture.TAP) {
                        listener.onCursorClick(cursorX, cursorY);
                    } else if (g == VirtualMouse.Gesture.LONG_PRESS) {
                        listener.onCursorLongClick(cursorX, cursorY);
                    }
                }
                twoFinger = false;
                scrolling = false;
                showCursor();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(fireLongPress);
                twoFinger = false;
                scrolling = false;
                invalidate();
                return true;
            }
            default:
                return true;
        }
    }

    private float midY(MotionEvent e) {
        return (e.getY(0) + e.getY(1)) / 2f;
    }

    private float span(MotionEvent e) {
        return VirtualMouse.distance(e.getX(0), e.getY(0), e.getX(1), e.getY(1));
    }
}
