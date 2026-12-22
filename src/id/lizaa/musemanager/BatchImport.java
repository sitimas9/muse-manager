package id.lizaa.musemanager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Impor proxy massal: satu proxy per baris, format sama seperti
 * ProxyParser (user:pass@host:port, scheme://..., https token-hostname,
 * host:port:user:pass, host:port).
 *
 * Baris kosong dilewati. Baris yang gagal dibaca dilaporkan per nomor
 * baris TANPA mengutip isi barisnya (bisa mengandung password).
 * Duplikat persis (host:port + username yang sama, jenis apa pun)
 * dilewati, baik terhadap akun yang sudah ada maupun sesama baris.
 *
 * Kelas murni Java (tanpa Android) supaya bisa dites di desktop.
 */
public class BatchImport {

    public static class BatchResult {
        /** Proxy valid yang siap jadi akun, urut sesuai urutan baris. */
        public final List<ProxyParser.Result> valid = new ArrayList<>();
        /** Pesan error per baris, mis. "Baris 3: Port ... bukan angka." */
        public final List<String> errors = new ArrayList<>();
        /** Jumlah baris dilewati karena duplikat. */
        public int duplicates = 0;
        /** Jumlah baris kosong dilewati. */
        public int blankLines = 0;
    }

    /** Kunci duplikat: host (huruf kecil) + port + username. */
    public static String dedupeKey(String host, int port, String username) {
        return (host == null ? "" : host.trim().toLowerCase(java.util.Locale.ROOT)) + ":" + port
                + "|" + (username == null ? "" : username);
    }

    public static String dedupeKey(ProxyParser.Result r) {
        return dedupeKey(r.host, r.port, r.username);
    }

    /**
     * Baca teks banyak baris. existingKeys = kunci duplikat akun yang
     * sudah ada (lihat dedupeKey). Tidak mengubah existingKeys.
     */
    public static BatchResult parseBatch(String text, Set<String> existingKeys) {
        BatchResult out = new BatchResult();
        if (text == null) return out;
        Set<String> seen = new HashSet<>();
        if (existingKeys != null) seen.addAll(existingKeys);
        String[] lines = text.split("\r\n|\r|\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                out.blankLines++;
                continue;
            }
            try {
                ProxyParser.Result r = ProxyParser.parse(line);
                if (!seen.add(dedupeKey(r))) {
                    out.duplicates++;
                    continue;
                }
                out.valid.add(r);
            } catch (IllegalArgumentException e) {
                // Jangan kutip isi baris: bisa mengandung password.
                out.errors.add("Baris " + (i + 1) + ": " + e.getMessage());
            }
        }
        return out;
    }

    /**
     * Nomor akun otomatis berikutnya: lanjut dari nama "Akun N" terbesar
     * yang sudah ada. Bila belum ada, mulai dari 1.
     */
    public static int nextAccountNumber(List<String> existingNames) {
        int max = 0;
        if (existingNames != null) {
            for (String name : existingNames) {
                if (name == null) continue;
                String n = name.trim();
                if (!n.startsWith("Akun ")) continue;
                String tail = n.substring(5).trim();
                if (tail.isEmpty()) continue;
                boolean numeric = true;
                for (int i = 0; i < tail.length(); i++) {
                    if (!Character.isDigit(tail.charAt(i))) { numeric = false; break; }
                }
                if (!numeric) continue;
                try {
                    max = Math.max(max, Integer.parseInt(tail));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return max + 1;
    }
}
