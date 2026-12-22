package id.lizaa.musemanager;

import org.json.JSONArray;
import org.json.JSONObject;

/** Identitas repo dan parser versi rilis utama terdahulu. */
public class UpdateChecker {
    public static final String REPO = "sitimas9/muse-manager";
    public static class Release {
        public String tagName;       // mis. "v3.1" atau "3.1"
        public String version;       // tagName tanpa awalan v
        public String name;
        public String notes;         // body release (markdown mentah)
        public String apkUrl;        // browser_download_url aset .apk
        public long apkSize;         // byte, 0 bila tidak diketahui
    }

    static Release parseRelease(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Release r = new Release();
        r.tagName = o.optString("tag_name", "");
        r.version = stripV(r.tagName);
        r.name = o.optString("name", r.tagName);
        r.notes = o.optString("body", "");
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.optString("name", "");
                if (name.toLowerCase().endsWith(".apk")) {
                    r.apkUrl = asset.optString("browser_download_url", "");
                    r.apkSize = asset.optLong("size", 0);
                    break;
                }
            }
        }
        if (r.version.isEmpty() || r.apkUrl == null || r.apkUrl.isEmpty()) return null;
        return r;
    }

    static String stripV(String tag) {
        if (tag == null) return "";
        String t = tag.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        return t;
    }

    /**
     * Bandingkan versi "3.10" vs "3.2" per segmen angka.
     * @return positif bila a lebih baru dari b, 0 sama, negatif lebih lama.
     */
    public static int compareVersions(String a, String b) {
        String[] pa = stripV(a).split("[^0-9]+");
        String[] pb = stripV(b).split("[^0-9]+");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length && !pa[i].isEmpty() ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length && !pb[i].isEmpty() ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Cuplikan catatan rilis buat dialog (maks ~600 karakter). */
    public static String notesSnippet(String notes) {
        if (notes == null) return "";
        String n = notes.trim();
        if (n.length() <= 600) return n;
        return n.substring(0, 600).trim() + "…";
    }
}
