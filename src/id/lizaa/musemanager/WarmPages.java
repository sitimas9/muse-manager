package id.lizaa.musemanager;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.webkit.WebView;
import java.util.LinkedHashMap;

/** Maksimal dua halaman langsung diparkir. Proxy selalu membatalkan seluruh cache. */
final class WarmPages {
    private static final long TTL = 5 * 60_000;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final LinkedHashMap<String,Slot> slots = new LinkedHashMap<>();

    private final class Slot implements Runnable {
        final WebView page;
        final String key;
        final long saved = SystemClock.elapsedRealtime();
        Slot(String key, WebView page) { this.key=key; this.page=page; }
        @Override public void run() {
            if (slots.get(key) == this) remove(key);
        }
    }

    void keep(String key, WebView view) {
        remove(key);
        while (slots.size() >= 2) remove(slots.keySet().iterator().next());
        if (view.getParent() instanceof ViewGroup) ((ViewGroup)view.getParent()).removeView(view);
        view.getSettings().setBlockNetworkLoads(true);
        view.onPause();
        view.clearFocus();
        Slot slot = new Slot(key,view);
        slots.put(key,slot);
        timer.postDelayed(slot,TTL);
    }

    WebView take(String key) {
        Slot slot = slots.remove(key);
        if (slot == null) return null;
        timer.removeCallbacks(slot);
        if (SystemClock.elapsedRealtime() - slot.saved >= TTL || HubTools.origin(slot.page.getUrl()).isEmpty()) {
            slot.page.destroy();
            return null;
        }
        return slot.page;
    }

    void remove(String key) {
        Slot slot = slots.remove(key);
        if (slot != null) {
            timer.removeCallbacks(slot);
            slot.page.stopLoading();
            slot.page.destroy();
        }
    }

    void clear() { while (!slots.isEmpty()) remove(slots.keySet().iterator().next()); }
    int size() { return slots.size(); }
}
