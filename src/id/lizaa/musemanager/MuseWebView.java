package id.lizaa.musemanager;

import android.content.Context;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;

/** Terapkan kunci keyboard di sambungan input Android, tanpa mengubah fokus DOM. */
final class MuseWebView extends WebView {
    private boolean locked;
    MuseWebView(Context context) { super(context); }

    void lockKeyboard(boolean value) {
        if (locked == value) return;
        locked = value;
        InputMethodManager imm = getContext().getSystemService(InputMethodManager.class);
        if (imm == null || !isAttachedToWindow()) return;
        if (value) imm.hideSoftInputFromWindow(getWindowToken(),0);
        if (hasFocus()) imm.restartInput(this);
    }

    boolean keyboardLocked() { return locked; }

    @Override public boolean onCheckIsTextEditor() {
        return !locked && super.onCheckIsTextEditor();
    }

    @Override public InputConnection onCreateInputConnection(EditorInfo info) {
        return locked ? null : super.onCreateInputConnection(info);
    }

    /** Kirim roda mouse di posisi kursor agar WebView memilih panel, iframe atau kanvas. */
    void scrollAt(float x, float y, float dy) {
        int w = getWidth(), h = getHeight();
        if (w < 1 || h < 1 || dy == 0) return;
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        pointer.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = VirtualMouse.clamp(x,0,w-1);
        coords.y = VirtualMouse.clamp(y,0,h-1);
        float factor = ViewConfiguration.get(getContext()).getScaledVerticalScrollFactor();
        coords.setAxisValue(MotionEvent.AXIS_VSCROLL,dy / Math.max(1f,factor));
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now,now,MotionEvent.ACTION_SCROLL,1,
                new MotionEvent.PointerProperties[]{pointer},new MotionEvent.PointerCoords[]{coords},
                0,0,1f,1f,0,0,InputDevice.SOURCE_MOUSE,0);
        try {
            if (!dispatchGenericMotionEvent(event))
                evaluateJavascript(scrollFallback(coords.x/w,coords.y/h,-dy/h),null);
        } finally { event.recycle(); }
    }

    static String scrollFallback(float fx,float fy,float dy) {
        return "(function(){const v=window.visualViewport||window;"
                + "const w=v.width||innerWidth,h=v.height||innerHeight;"
                + "const x=" + fx + "*w,y=" + fy + "*h,d=" + dy + "*h;"
                + "let el=document.elementFromPoint(x,y);if(!el)return;"
                + "if(!el.dispatchEvent(new WheelEvent('wheel',{bubbles:true,cancelable:true,"
                + "composed:true,clientX:x,clientY:y,deltaY:d})))return;"
                + "for(let a=el;a;a=a.parentElement){"
                + "if(a.scrollHeight<=a.clientHeight||!/(auto|scroll|overlay)/.test(getComputedStyle(a).overflowY))continue;"
                + "let old=a.scrollTop;a.scrollTop+=d;"
                + "if(old!==a.scrollTop||getComputedStyle(a).overscrollBehaviorY==='contain')return;}"
                + "window.scrollBy(0,d);})()";
    }

    static final int DESKTOP_WIDTH = 1280;

    void layoutMode(boolean desktop, String mobileAgent, String desktopAgent) {
        android.webkit.WebSettings settings = getSettings();
        settings.setUseWideViewPort(desktop);
        settings.setLoadWithOverviewMode(desktop);
        int px = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        setInitialScale(desktop ? Math.max(1,Math.round(px*100f/DESKTOP_WIDTH)) : 0);
        settings.setUserAgentString(desktop ? desktopAgent : mobileAgent);
    }

    /** Pertahankan lebar saat halaman memperbarui meta viewport. */
    static String viewport(boolean desktop) {
        String content = desktop ? "width=" + DESKTOP_WIDTH + ",user-scalable=yes,maximum-scale=5"
                : "width=device-width,initial-scale=1,user-scalable=yes,maximum-scale=5";
        return "(function(){"
                + "if(window.__mmViewportObserver)window.__mmViewportObserver.disconnect();"
                + "if(!document.head)return;const target='" + content + "';"
                + "function apply(){let tags=document.head.querySelectorAll('meta[name=viewport i]');"
                + "if(!tags.length){const m=document.createElement('meta');m.name='viewport';"
                + "m.content=target;document.head.appendChild(m);return;}"
                + "tags.forEach(m=>{if(m.content!==target)m.content=target;});}"
                + "apply();window.__mmViewportObserver=new MutationObserver(apply);"
                + "window.__mmViewportObserver.observe(document.head,{childList:true,subtree:true,"
                + "attributes:true,attributeFilter:['content','name']});})()";
    }
}
