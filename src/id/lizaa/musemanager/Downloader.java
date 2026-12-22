package id.lizaa.musemanager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Unduh file dari WebView LEWAT proxy akun (v3.3).
 *
 * Menggantikan Android DownloadManager yang jalan di luar proxy sehingga
 * IP asli + cookie sesi bocor ke host unduhan. Di sini koneksi dibuat
 * manual di atas ProxyTunnel yang sama dengan Cek IP:
 * - Cookie + User-Agent hanya dikirim di dalam terowongan.
 * - Cookie hanya untuk URL HTTPS awal. Redirect tidak mewarisi cookie.
 * - Fail-closed: proxy terkonfigurasi tapi terowongan gagal = unduhan
 *   batal dengan error, TIDAK PERNAH jatuh ke koneksi langsung.
 *
 * Panggil dari background thread.
 */
public class Downloader {
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int MAX_REDIRECTS = 5;

    /** Tujuan penulisan file; dibuka setelah header final diterima. */
    public interface Sink {
        OutputStream open(String fileName, String mimeType, long totalBytes) throws Exception;
        void commit() throws Exception;
        void abort();
    }

    public interface Progress {
        void onProgress(long doneBytes, long totalBytes) throws IOException;
        default void check() throws IOException {}
        default void connected(Socket socket) throws IOException {}
    }

    public static class Result {
        public String fileName;
        public long bytes;
    }

    /**
     * Unduh url ke sink. cookie/userAgent boleh null/kosong.
     * @throws Exception dengan pesan Bahasa Indonesia bila gagal.
     */
    /** Keputusan rute download (v3.4), dipisah biar bisa dites. */
    public enum Route { ASK, PROXY, DIRECT }

    public static Route decideRoute(boolean hasProxy, boolean alwaysProxy) {
        if (!hasProxy) return Route.DIRECT;
        return alwaysProxy ? Route.PROXY : Route.ASK;
    }

    public static Result download(Account a, String url, String cookie, String userAgent,
                                  String mimeHint, Sink sink, Progress progress) throws Exception {
        return download(a, url, cookie, userAgent, mimeHint, sink, progress, true);
    }

    /**
     * viaProxy=false: koneksi langsung atas pilihan sadar pengguna
     * (dialog per download); cookie strip + MediaStore tetap sama.
     */
    public static Result download(Account a, String url, String cookie, String userAgent,
                                  String mimeHint, Sink sink, Progress progress,
                                  boolean viaProxy) throws Exception {
        URI current = parseHttpUri(url);
        URI origin = current;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (progress != null) progress.check();
            boolean https = "https".equalsIgnoreCase(current.getScheme());
            String host = current.getHost();
            int port = current.getPort() >= 0 ? current.getPort() : (https ? 443 : 80);
            Socket tunnel = ProxyTunnel.open(a, host, port, CONNECT_TIMEOUT_MS, viaProxy);
            Socket conn = tunnel;
            try {
                if (progress != null) progress.connected(tunnel);
                conn.setSoTimeout(READ_TIMEOUT_MS);
                if (https) {
                    conn = ProxyTunnel.wrapTls(tunnel, host, port, READ_TIMEOUT_MS);
                }
                boolean sendCookie = allowCookie(origin, current, hop);
                writeRequest(conn.getOutputStream(), current, host, port, https,
                        sendCookie ? cookie : null, userAgent);
                InputStream in = conn.getInputStream();
                byte[] headBytes = ProxyTunnel.readHead(in);
                if (headBytes == null) throw new IOException("Tidak ada balasan dari " + host);
                String head = new String(headBytes, StandardCharsets.ISO_8859_1);
                String[] lines = head.split("\r\n");
                int status = parseStatus(lines[0]);
                Map<String, String> headers = parseHeaders(lines);

                if (status == 301 || status == 302 || status == 303
                        || status == 307 || status == 308) {
                    String location = headers.get("location");
                    if (location == null || location.isEmpty()) {
                        throw new IOException(host + " redirect tanpa tujuan (HTTP " + status + ")");
                    }
                    if (hop == MAX_REDIRECTS) {
                        throw new IOException("Terlalu banyak redirect (>" + MAX_REDIRECTS + ")");
                    }
                    current = resolveRedirect(current, location);
                    continue; // finally menutup socket; hop berikutnya terowongan baru
                }
                if (status < 200 || status >= 300) {
                    throw new IOException(host + " membalas HTTP " + status
                            + " — unduhan dibatalkan");
                }

                String mime = headers.get("content-type");
                if (mime != null) {
                    int semi = mime.indexOf(';');
                    if (semi >= 0) mime = mime.substring(0, semi).trim();
                }
                if (mime == null || mime.isEmpty()) mime = mimeHint;
                String fileName = fileNameFrom(headers.get("content-disposition"),
                        current.toString(), mime);
                long total = parseLong(headers.get("content-length"), -1);
                boolean chunked = "chunked".equalsIgnoreCase(
                        String.valueOf(headers.get("transfer-encoding")).trim());

                long done;
                try {
                    try (OutputStream out = sink.open(fileName, mime, total)) {
                        done = streamBody(in, out, chunked, total, progress);
                    }
                    if (progress != null) progress.check();
                    sink.commit();
                } catch (Exception e) {
                    sink.abort();
                    throw e;
                }
                Result r = new Result();
                r.fileName = fileName;
                r.bytes = done;
                return r;
            } finally {
                ProxyTunnel.closeQuiet(conn);
                if (conn != tunnel) ProxyTunnel.closeQuiet(tunnel);
            }
        }
        throw new IOException("Terlalu banyak redirect (>" + MAX_REDIRECTS + ")");
    }

    // ---------------------------------------------------------------- logika murni (dites)

    /** Cookie WebView terikat pada URL awal, termasuk path. */
    static boolean allowCookie(URI origin, URI target, int hop) {
        return hop == 0 && !shouldStripCookie(origin, target) && "https".equalsIgnoreCase(target.getScheme())
                && target.getHost() != null && target.getRawUserInfo() == null;
    }

    /** Cookie hanya boleh ke host asal; host beda = buang. */
    static boolean shouldStripCookie(String originHost, String targetHost) {
        if (originHost == null || targetHost == null) return true;
        return !originHost.equalsIgnoreCase(targetHost);
    }

    static boolean shouldStripCookie(URI origin, URI target) {
        if (shouldStripCookie(origin.getHost(), target.getHost())
                || !origin.getScheme().equalsIgnoreCase(target.getScheme())) return true;
        int defaultPort = "https".equalsIgnoreCase(origin.getScheme()) ? 443 : 80;
        return (origin.getPort() < 0 ? defaultPort : origin.getPort())
                != (target.getPort() < 0 ? defaultPort : target.getPort());
    }

    /** Selesaikan Location redirect (absolut maupun relatif). */
    static URI resolveRedirect(URI base, String location) throws IOException {
        try {
            URI resolved = base.resolve(location.trim());
            if ("https".equalsIgnoreCase(base.getScheme()) && !"https".equalsIgnoreCase(resolved.getScheme())) {
                throw new IOException("Pengalihan ke koneksi tidak aman dibatalkan");
            }
            return parseHttpUri(resolved.toString());
        } catch (IllegalArgumentException e) {
            throw new IOException("Tujuan redirect tidak valid");
        }
    }

    static URI parseHttpUri(String url) throws IOException {
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (Exception e) {
            throw new IOException("URL unduhan tidak valid");
        }
        if (uri.getRawUserInfo() != null) throw new IOException("Kredensial dalam URL tidak diizinkan");
        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new IOException("Skema URL tidak didukung: " + scheme);
        }
        if (uri.getHost() == null) throw new IOException("URL unduhan tanpa host");
        return uri;
    }

    /**
     * Nama file dari Content-Disposition, lalu segmen terakhir URL,
     * lalu "unduhan" + ekstensi dari mime. Hasil selalu tersanitasi.
     */
    static String fileNameFrom(String contentDisposition, String url, String mimeType) {
        String name = null;
        if (contentDisposition != null) {
            name = dispositionParam(contentDisposition, "filename*");
            if (name != null) {
                // RFC 5987: charset'lang'nilai-ter-encode
                int q1 = name.indexOf('\'');
                int q2 = q1 >= 0 ? name.indexOf('\'', q1 + 1) : -1;
                if (q2 >= 0) name = percentDecode(name.substring(q2 + 1));
            }
            if (name == null || name.isEmpty()) {
                name = dispositionParam(contentDisposition, "filename");
            }
        }
        if (name == null || name.trim().isEmpty()) {
            try {
                String path = URI.create(url).getPath();
                if (path != null) {
                    int slash = path.lastIndexOf('/');
                    if (slash >= 0 && slash + 1 < path.length()) {
                        name = percentDecode(path.substring(slash + 1));
                    }
                }
            } catch (Exception ignored) {}
        }
        if (name == null || name.trim().isEmpty()) {
            name = "unduhan" + extensionForMime(mimeType);
        }
        return sanitizeFileName(name);
    }

    /** Buang path, karakter kontrol/terlarang, titik di depan; batasi panjang. */
    static String sanitizeFileName(String name) {
        if (name == null) return "unduhan";
        String s = name.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F || "<>:\"|?*".indexOf(c) >= 0) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        s = sb.toString().trim();
        while (s.startsWith(".")) s = s.substring(1).trim();
        if (s.isEmpty()) return "unduhan";
        if (s.length() > 120) {
            int dot = s.lastIndexOf('.');
            String ext = dot > 0 && s.length() - dot <= 10 ? s.substring(dot) : "";
            s = s.substring(0, 120 - ext.length()) + ext;
        }
        return s;
    }

    private static String dispositionParam(String disposition, String key) {
        String lower = disposition.toLowerCase(Locale.ROOT);
        int i = lower.indexOf(key.toLowerCase(Locale.ROOT) + "=");
        if (i < 0) return null;
        // filename= tidak boleh menangkap filename*= (dan sebaliknya)
        if (!key.endsWith("*") && lower.startsWith("filename*=", i)) {
            int next = lower.indexOf("filename=", i + 1);
            if (next < 0) return null;
            i = next;
        }
        String rest = disposition.substring(i + key.length() + 1).trim();
        if (rest.startsWith("\"")) {
            int end = rest.indexOf('"', 1);
            return end > 0 ? rest.substring(1, end) : rest.substring(1);
        }
        int semi = rest.indexOf(';');
        return (semi >= 0 ? rest.substring(0, semi) : rest).trim();
    }

    private static String percentDecode(String s) {
        try {
            // URLDecoder mengubah '+' jadi spasi; di path/filename '+' literal.
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /**
     * MIME buat membuka file hasil download (v3.10, tombol "Buka file").
     * Ekstensi nama file yang dikenal menang: server/CDN sering salah
     * label (gambar dikirim application/octet-stream atau text/html).
     * Ekstensi tidak dikenal = pakai mime dari server/halaman bila
     * spesifik; terakhir "*\/*" biar Android menawarkan pilihan aplikasi
     * ketimbang gagal diam-diam.
     */
    static String mimeForOpen(String fileName, String mimeHint) {
        String byExtension = mimeForExtension(fileName);
        if (byExtension != null) return byExtension;
        String hint = normalizeMime(mimeHint);
        if (hint != null && !hint.equals("application/octet-stream")
                && !hint.endsWith("/*")) {
            return hint;
        }
        return "*/*";
    }

    /** "Image/PNG; charset=x" -> "image/png"; bukan mime valid -> null. */
    private static String normalizeMime(String mime) {
        if (mime == null) return null;
        String m = mime;
        int semi = m.indexOf(';');
        if (semi >= 0) m = m.substring(0, semi);
        m = m.trim().toLowerCase(Locale.ROOT);
        int slash = m.indexOf('/');
        if (slash <= 0 || slash == m.length() - 1) return null;
        if (m.indexOf(' ') >= 0 || m.indexOf('/') != m.lastIndexOf('/')) return null;
        return m;
    }

    private static String mimeForExtension(String fileName) {
        if (fileName == null) return null;
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) return null;
        switch (fileName.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "bmp": return "image/bmp";
            case "svg": return "image/svg+xml";
            case "mp4": return "video/mp4";
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "mkv": return "video/x-matroska";
            case "mp3": return "audio/mpeg";
            case "wav": return "audio/wav";
            case "ogg": return "audio/ogg";
            case "m4a": return "audio/mp4";
            case "pdf": return "application/pdf";
            case "txt": case "md": case "log": return "text/plain";
            case "csv": return "text/csv";
            case "json": return "application/json";
            case "zip": return "application/zip";
            case "gz": return "application/gzip";
            case "tar": return "application/x-tar";
            case "apk": return "application/vnd.android.package-archive";
            case "doc": return "application/msword";
            case "docx": return "application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document";
            case "xls": return "application/vnd.ms-excel";
            case "xlsx": return "application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet";
            case "ppt": return "application/vnd.ms-powerpoint";
            case "pptx": return "application/vnd.openxmlformats-officedocument"
                    + ".presentationml.presentation";
            default: return null;
        }
    }

    private static String extensionForMime(String mime) {
        if (mime == null) return "";
        switch (mime.toLowerCase(Locale.ROOT).trim()) {
            case "application/pdf": return ".pdf";
            case "image/png": return ".png";
            case "image/jpeg": return ".jpg";
            case "image/gif": return ".gif";
            case "image/webp": return ".webp";
            case "video/mp4": return ".mp4";
            case "audio/mpeg": return ".mp3";
            case "text/plain": return ".txt";
            case "application/zip": return ".zip";
            case "application/json": return ".json";
            default: return "";
        }
    }

    // ---------------------------------------------------------------- HTTP manual

    private static boolean unsafeHeader(String value) {
        return value != null && (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0);
    }

    static void writeRequest(OutputStream out, URI uri, String host, int port,
                                     boolean https, String cookie, String userAgent)
            throws IOException {
        if (unsafeHeader(cookie) || unsafeHeader(userAgent)) {
            throw new IOException("Header unduhan tidak valid");
        }
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        String hostHeader = host.contains(":") ? "[" + host + "]" : host;
        int defaultPort = https ? 443 : 80;
        if (port != defaultPort) hostHeader += ":" + port;
        StringBuilder req = new StringBuilder();
        req.append("GET ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(hostHeader).append("\r\n");
        req.append("User-Agent: ").append(userAgent == null || userAgent.isEmpty()
                ? "MuseManagerOurs/3.4" : userAgent).append("\r\n");
        req.append("Accept: */*\r\n");
        req.append("Accept-Encoding: identity\r\n");
        if (https && cookie != null && !cookie.isEmpty()) {
            req.append("Cookie: ").append(cookie).append("\r\n");
        }
        req.append("Connection: close\r\n\r\n");
        out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static int parseStatus(String statusLine) throws IOException {
        String[] parts = statusLine.split(" ");
        if (parts.length < 2) throw new IOException("Balasan HTTP tidak valid: " + statusLine);
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IOException("Balasan HTTP tidak valid: " + statusLine);
        }
    }

    private static Map<String, String> parseHeaders(String[] lines) {
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(colon + 1).trim());
            }
        }
        return headers;
    }

    private static long parseLong(String s, long fallback) {
        if (s == null) return fallback;
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private static long streamBody(InputStream in, OutputStream out, boolean chunked,
                                   long total, Progress progress) throws IOException {
        long done = 0;
        byte[] buf = new byte[65536];
        if (chunked) {
            while (true) {
                String sizeLine = ProxyTunnel.readLine(in);
                int semi = sizeLine.indexOf(';');
                if (semi >= 0) sizeLine = sizeLine.substring(0, semi);
                int size;
                try {
                    size = Integer.parseInt(sizeLine.trim(), 16);
                } catch (NumberFormatException e) {
                    throw new IOException("Balasan chunked tidak valid");
                }
                if (size < 0) throw new IOException("Ukuran potongan negatif");
                if (size == 0) {
                    while (!ProxyTunnel.readLine(in).isEmpty()) { /* trailer */ }
                    break;
                }
                int remaining = size;
                while (remaining > 0) {
                    int n = in.read(buf, 0, Math.min(buf.length, remaining));
                    if (n < 0) throw new IOException("Koneksi putus di tengah unduhan");
                    out.write(buf, 0, n);
                    remaining -= n;
                    done += n;
                    if (progress != null) progress.onProgress(done, total);
                }
                ProxyTunnel.readLine(in); // CRLF setelah chunk
            }
        } else if (total >= 0) {
            long remaining = total;
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) throw new IOException("Koneksi putus di tengah unduhan ("
                        + done + " dari " + total + " byte)");
                out.write(buf, 0, n);
                remaining -= n;
                done += n;
                if (progress != null) progress.onProgress(done, total);
            }
        } else {
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                done += n;
                if (progress != null) progress.onProgress(done, total);
            }
        }
        return done;
    }
}
