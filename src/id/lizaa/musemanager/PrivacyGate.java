package id.lizaa.musemanager;

import android.app.Activity;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

/** Kunci tampilan opsional. PIN dan biometrik hanya diproses Android. */
final class PrivacyGate {
    static final int REQUEST = 501;
    private final Activity host;
    private final SharedPreferences prefs;
    private final ArrayList<Runnable> pending = new ArrayList<>();
    private Dialog shield;
    private Runnable verified;
    private CancellationSignal signal;
    private boolean verifyingPin;
    private boolean enabled;
    private boolean stopped;

    PrivacyGate(Activity host) {
        this.host = host;
        prefs = host.getSharedPreferences("privacy", Activity.MODE_PRIVATE);
        enabled = prefs.getBoolean("lock", false);
        if (enabled) cover();
    }

    boolean enabled() { return enabled; }
    boolean locked() { return shield != null; }

    void whenOpen(Runnable task) {
        if (host.isFinishing() || host.isDestroyed()) return;
        if (locked()) pending.add(task);
        else task.run();
    }

    void toggle() {
        if (locked() || verified != null) return;
        boolean desired = !enabled;
        authenticate(() -> {
            if (stopped || (locked() && desired)) return;
            if (!prefs.edit().putBoolean("lock", desired).commit()) {
                message("Pengaturan kunci gagal disimpan.");
                return;
            }
            enabled = desired;
            if (enabled) host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            else { reveal(); host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE); }
            message(enabled ? "Kunci privasi aktif." : "Kunci privasi mati.");
        });
    }

    void start() { stopped = false; }

    void stop() {
        stopped = true;
        if (!verifyingPin) cancelAuth();
        if (enabled && !host.isFinishing()) cover();
    }

    void destroy() {
        cancelAuth();
        pending.clear();
        if (shield != null) shield.dismiss();
        shield = null;
    }

    private void cover() {
        if (locked()) return;
        host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        shield = new Dialog(host, R.style.MuseTheme);
        shield.setCancelable(false);
        shield.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        TextView title = new TextView(host);
        title.setText("Muse Manager terkunci");
        title.setTextSize(22);
        panel.addView(title);
        Button unlock = new Button(host);
        unlock.setText("Buka kunci");
        unlock.setOnClickListener(v -> authenticate(this::reveal));
        panel.addView(unlock);
        Button exit = new Button(host);
        exit.setText("Tutup");
        exit.setOnClickListener(v -> host.finish());
        panel.addView(exit);
        shield.setContentView(panel);
        shield.show();
        shield.getWindow().setLayout(-1, -1);
    }

    private void reveal() {
        if (stopped || shield == null || host.isFinishing()) return;
        shield.dismiss();
        shield = null;
        ArrayList<Runnable> copy = new ArrayList<>(pending);
        pending.clear();
        for (Runnable task : copy) whenOpen(task);
    }

    private void authenticate(Runnable action) {
        if (verified != null || stopped) return;
        KeyguardManager km = host.getSystemService(KeyguardManager.class);
        if (km == null || !km.isDeviceSecure()) {
            message("Atur PIN atau kata sandi layar di Android terlebih dahulu.");
            return;
        }
        verified = action;
        if (Build.VERSION.SDK_INT < 28) {
            pin();
            return;
        }
        try {
            CancellationSignal token = signal = new CancellationSignal();
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(host)
                    .setTitle("Konfirmasi identitas").setSubtitle("Muse Manager Uji");
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(
                        android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
                        | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            } else {
                b.setNegativeButton("Pakai kunci layar", host.getMainExecutor(),
                        (d, which) -> { if (token == signal) pin(); });
            }
            b.build().authenticate(token, host.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (token == signal) complete(true);
                }
                @Override public void onAuthenticationError(int code, CharSequence error) {
                    if (token != signal) return;
                    if (code == 5 || code == 10 || code == 13) complete(false);
                    else pin();
                }
            });
        } catch (RuntimeException e) { pin(); }
    }

    private void pin() {
        signal = null;
        if (verified == null || verifyingPin) return;
        try {
            Intent intent = host.getSystemService(KeyguardManager.class)
                    .createConfirmDeviceCredentialIntent("Muse Manager", "Konfirmasi kunci layar");
            if (intent == null) throw new IllegalStateException();
            verifyingPin = true;
            host.startActivityForResult(intent, REQUEST);
        } catch (RuntimeException e) {
            complete(false);
            message("Konfirmasi layar tidak tersedia.");
        }
    }

    void result(int resultCode) {
        if (verifyingPin) complete(resultCode == Activity.RESULT_OK);
    }

    private void complete(boolean success) {
        signal = null;
        verifyingPin = false;
        Runnable action = verified;
        verified = null;
        if (success && action != null && !host.isFinishing() && !host.isDestroyed()) action.run();
    }

    private void cancelAuth() {
        CancellationSignal old = signal;
        complete(false);
        if (old != null) old.cancel();
    }

    private void message(String s) { Toast.makeText(host, s, Toast.LENGTH_LONG).show(); }
}
