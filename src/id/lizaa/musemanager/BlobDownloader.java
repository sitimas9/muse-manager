package id.lizaa.musemanager;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * Download blob:/data: (v3.9).
 *
 * muse.ai menyerahkan banyak file (video hasil generate, ekspor File
 * sistem) sebagai blob: URL — file-nya SUDAH ada di memori halaman,
 * tidak ada request jaringan baru. Di v3.8 download jenis ini ditolak
 * toast "belum didukung". Sekarang:
 * - blob: JS fetch(blobUrl) -> arrayBuffer disimpan di window.__mmDl,
 *   native menariknya per potongan base64 256KB lewat
 *   evaluateJavascript (kebalikan pola UploadInjector), ditulis
 *   streaming ke MediaStore Downloads. Buffer halaman dibersihkan
 *   setelah selesai/gagal.
 * - data: diparse langsung di native (base64 atau percent-encoded).
 *
 * Karena byte-nya sudah di halaman, TIDAK ada lalu lintas jaringan:
 * tidak ada dialog rute proxy, tidak ada IP/cookie yang bocor, kuota
 * proxy tidak kepotong. Batas 200MB biar buffer halaman + base64
 * tidak meledakkan memori WebView.
 */
public final class BlobDownloader {

    private BlobDownloader() {
    }

    public static final int CHUNK_BYTES = 256 * 1024;
    public static final long MAX_BYTES = 200L * 1024 * 1024;

    public static boolean isBlobUrl(String url) {
        return url != null && url.regionMatches(true, 0, "blob:", 0, 5);
    }

    public static boolean isDataUrl(String url) {
        return url != null && url.regionMatches(true, 0, "data:", 0, 5);
    }

    /** Jumlah potongan buat menarik size byte (0 byte = 0). */
    public static int chunkCount(long size) {
        if (size <= 0) return 0;
        return (int) ((size + CHUNK_BYTES - 1) / CHUNK_BYTES);
    }

    /** Offset byte potongan ke-index. */
    public static long chunkOffset(int index) {
        return (long) index * CHUNK_BYTES;
    }

    /** Panjang potongan ke-index (terakhir bisa lebih pendek). */
    public static int chunkLength(long size, int index) {
        if (size <= 0 || index < 0) return 0;
        long start = chunkOffset(index);
        if (start >= size) return 0;
        return (int) Math.min(CHUNK_BYTES, size - start);
    }

    public static boolean exceedsCap(long size) {
        return size > MAX_BYTES;
    }

    /**
     * Nama file blob/data: dari Content-Disposition bila ada, else
     * nama saran halaman (atribut download anchor), else
     * "unduhan"+ekstensi mime. Segmen path blob: itu UUID, jangan
     * dipakai jadi nama.
     */
    static String fileNameFor(String contentDisposition, String suggestedName,
                              String mimeType) {
        if (suggestedName != null && !suggestedName.trim().isEmpty()) {
            return Downloader.sanitizeFileName(suggestedName);
        }
        // URL kosong: fileNameFrom jatuh ke disposition / fallback mime.
        return Downloader.fileNameFrom(contentDisposition, "", mimeType);
    }

    // ---------------------------------------------------------------- data:

    public static class DataUrl {
        public String mime;
        public byte[] bytes;
    }

    /**
     * Parse data:[mime][;base64],<data>. Tanpa mime = text/plain
     * (RFC 2397). Lempar Exception pesan Bahasa Indonesia bila rusak
     * atau lewat batas 200MB.
     */
    public static DataUrl parseDataUrl(String url) throws Exception {
        if (!isDataUrl(url)) throw new Exception("Bukan data URL");
        int comma = url.indexOf(',');
        if (comma < 0) throw new Exception("Data URL rusak (tanpa koma pemisah)");
        String header = url.substring(5, comma);
        String payload = url.substring(comma + 1);
        boolean base64 = false;
        String mime = null;
        for (String part : header.split(";")) {
            String p = part.trim();
            if (p.equalsIgnoreCase("base64")) {
                base64 = true;
            } else if (!p.isEmpty() && mime == null && p.contains("/")) {
                mime = p.toLowerCase(Locale.ROOT);
            }
        }
        if (mime == null || mime.isEmpty()) mime = "text/plain";
        byte[] bytes;
        if (base64) {
            // Perkiraan kasar dulu biar string raksasa tidak didecode sia-sia.
            if ((long) payload.length() * 3 / 4 > MAX_BYTES) {
                throw new Exception("File terlalu besar buat download dari halaman"
                        + " (batas 200 MB)");
            }
            try {
                // Decoder strict (MimeDecoder diam-diam membuang karakter
                // rusak); whitespace dibuang dulu karena data URL boleh
                // mengandungnya.
                bytes = Base64.getDecoder().decode(
                        payload.replaceAll("\\s", ""));
            } catch (IllegalArgumentException e) {
                throw new Exception("Data URL base64 rusak");
            }
        } else {
            bytes = percentDecodeBytes(payload);
        }
        if (exceedsCap(bytes.length)) {
            throw new Exception("File terlalu besar buat download dari halaman"
                    + " (batas 200 MB)");
        }
        DataUrl d = new DataUrl();
        d.mime = mime;
        d.bytes = bytes;
        return d;
    }

    /** Percent-decode ke byte mentah (bukan string; data bisa biner). */
    static byte[] percentDecodeBytes(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }
        return out.toByteArray();
    }

    /**
     * Hasil evaluateJavascript itu JSON: string dibungkus petik dua.
     * Base64/status kita alfabetnya aman, jadi cukup kupas petiknya.
     */
    public static String unquoteJsResult(String value) {
        if (value == null) return null;
        String v = value.trim();
        if (v.equals("null")) return null;
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            return v.substring(1, v.length() - 1);
        }
        return v;
    }

    // ---------------------------------------------------------------- JS halaman

    /**
     * Mulai ambil blob: fetch -> arrayBuffer -> simpan di window.__mmDl.
     * Sekalian cari nama saran dari anchor <a download> yang href-nya
     * blob ini. Return "started".
     */
    public static String jsStart(String blobUrl) {
        return "(function(){"
                + "var name='';"
                + "try{var as=document.querySelectorAll('a[download]');"
                + "for(var i=0;i<as.length;i++){"
                + "if(as[i].href==='" + UploadInjector.jsEscape(blobUrl) + "')"
                + "{name=as[i].getAttribute('download')||'';break;}}}catch(e){}"
                + "var job=window.__mmDl={state:'loading',err:'',type:'',size:0,buf:null,"
                + "name:name};"
                + "fetch('" + UploadInjector.jsEscape(blobUrl) + "')"
                + ".then(function(r){return r.blob();})"
                + ".then(function(b){if(window.__mmDl!==job||b.size>209715200)throw Error();job.type=b.type||'';"
                + "return b.arrayBuffer();})"
                + ".then(function(ab){if(window.__mmDl!==job)return;job.buf=new Uint8Array(ab);"
                + "job.size=ab.byteLength;"
                + "job.state='ready';})"
                + ".catch(function(e){job.state='error';"
                + "job.err='read';});"
                + "return 'started';})()";
    }

    /**
     * Status: "loading", "ready:<size>:<type>:<name-uri-encoded>",
     * "error:<pesan>", atau "none" (buffer hilang, mis. halaman reload).
     */
    public static final String JS_STATUS =
            "(function(){var d=window.__mmDl;if(!d)return 'none';"
            + "if(d.state==='ready')return 'ready:'+d.size+':'"
            + "+encodeURIComponent(d.type||'')+':'"
            + "+encodeURIComponent(d.name||'');"
            + "if(d.state==='error')return 'error:'+d.err;"
            + "return 'loading';})()";

    /** Satu potongan base64 dari buffer halaman. */
    public static String jsChunk(long offset, int length) {
        return "(function(){var d=window.__mmDl;"
                + "if(!d||!d.buf)return '';"
                + "var sub=d.buf.subarray(" + offset + "," + (offset + length) + ");"
                + "var bin='';var STEP=32768;"
                + "for(var i=0;i<sub.length;i+=STEP){"
                + "bin+=String.fromCharCode.apply(null,sub.subarray(i,i+STEP));}"
                + "return btoa(bin);})()";
    }

    /** Bersihkan buffer halaman setelah selesai/gagal. */
    public static final String JS_CLEANUP =
            "(function(){try{delete window.__mmDl;}catch(e){"
            + "window.__mmDl=null;}return 'ok';})()";
}
