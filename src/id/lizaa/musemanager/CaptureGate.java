package id.lizaa.musemanager;

import android.Manifest;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.webkit.PermissionRequest;
import android.webkit.WebView;
import java.util.ArrayList;
import java.util.Arrays;

/** Persetujuan terbatas ke asal, halaman dan permintaan WebView saat ini. */
final class CaptureGate {
    private final MainActivity app;
    private AlertDialog prompt;
    private PermissionRequest pending;
    private WebView page;
    private int generation;
    private int requestCode = 610;
    private int inSystem = -1;
    boolean accessed;

    CaptureGate(MainActivity app) { this.app = app; }

    static String[] permissions(String[] resources) {
        if (resources == null || resources.length == 0) return new String[0];
        ArrayList<String> result = new ArrayList<>();
        for (String resource : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource))
                result.add(Manifest.permission.RECORD_AUDIO);
            else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource))
                result.add(Manifest.permission.CAMERA);
            else return new String[0];
        }
        return result.toArray(new String[0]);
    }

    void request(WebView owner, int generation, PermissionRequest request) {
        String[] needed = permissions(request.getResources());
        if (pending != null || inSystem != -1 || needed.length == 0 || request.getOrigin() == null
                || !app.permitsCapture(owner,generation,request.getOrigin().toString())) {
            request.deny(); return;
        }
        pending = request;
        page = owner;
        this.generation = generation;
        String label = needed.length > 1 ? "kamera dan mikrofon"
                : needed[0].equals(Manifest.permission.CAMERA) ? "kamera" : "mikrofon";
        prompt = new AlertDialog.Builder(app).setTitle("Izinkan " + label + "?")
                .setMessage("Permintaan dari " + HubTools.origin(owner.getUrl())
                        + " untuk halaman aktif. Tutup halaman untuk menghentikan akses.")
                .setOnCancelListener(d -> cancel(null))
                .setNegativeButton("Tolak", (d,w) -> cancel(null))
                .setPositiveButton("Izinkan sekali", (d,w) -> {
                    if (pending != request) return;
                    if (!current()) { cancel(null); return; }
                    for (String permission : needed) {
                        if (app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                            inSystem = requestCode++;
                            if (requestCode > 980) requestCode = 610;
                            try { app.requestPermissions(needed, inSystem); }
                            catch (RuntimeException e) { inSystem = -1; cancel(null); }
                            return;
                        }
                    }
                    grant();
                }).show();
    }

    void result(int code, String[] permissions, int[] results) {
        if (code != inSystem || inSystem == -1) return;
        inSystem = -1;
        if (pending == null) return;
        if (!Arrays.equals(permissions, permissions(pending.getResources())) || results.length != permissions.length) {
            cancel(null); return;
        }
        for (int status : results) if (status != PackageManager.PERMISSION_GRANTED) { cancel(null); return; }
        grant();
    }

    private boolean current() {
        return pending != null && app.permitsCapture(page,generation,pending.getOrigin().toString());
    }

    private void grant() {
        if (!current()) { cancel(null); return; }
        PermissionRequest request = pending;
        String[] resources = request.getResources();
        String[] needed = permissions(resources);
        if (needed.length == 0) { cancel(null); return; }
        for (String permission : needed)
            if (app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) { cancel(null); return; }
        pending = null; prompt = null; page = null;
        accessed = true;
        request.grant(resources);
    }

    void cancel(PermissionRequest revoked) {
        if (revoked != null && pending != revoked) return;
        PermissionRequest request = pending;
        pending = null;
        page = null;
        if (prompt != null) prompt.dismiss();
        prompt = null;
        if (request != null && revoked == null) request.deny();
    }
}
