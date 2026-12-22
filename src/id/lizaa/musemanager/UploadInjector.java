package id.lizaa.musemanager;

/**
 * Upload instan (v3.6): pemilih file Android dibuka LANGSUNG dari
 * toolbar tanpa menunggu JS halaman (muse.ai lewat proxy lambat /
 * halaman sibuk bikin pemilih file lama kebuka di v3.5). Setelah user
 * memilih file, byte file disuntik ke input[type=file] halaman:
 * base64 per potongan 256KB lewat evaluateJavascript ke array di sisi
 * halaman, lalu dirakit jadi File + DataTransfer, input.files diisi,
 * event input+change ditembak. Tanpa JS bridge.
 *
 * Batas total 60MB: di atas itu suntikan base64 boros memori, jadi
 * jatuh ke cara lama (klik input dari JS, pemilih file native WebView).
 */
public final class UploadInjector {

    private UploadInjector() {
    }

    public static final int CHUNK_BYTES = 256 * 1024;
    public static final long MAX_INJECT_BYTES = 60L * 1024 * 1024;
    public static final long STALE_PAGE_MS = 10L * 60 * 1000;

    /** Jumlah potongan base64 buat file sebesar size byte (0 byte = 0). */
    public static int chunkCount(long size) {
        if (size <= 0) return 0;
        return (int) ((size + CHUNK_BYTES - 1) / CHUNK_BYTES);
    }

    /** Panjang potongan ke-index (potongan terakhir bisa lebih pendek). */
    public static int chunkLength(long size, int index) {
        if (size <= 0 || index < 0) return 0;
        long start = (long) index * CHUNK_BYTES;
        if (start >= size) return 0;
        return (int) Math.min(CHUNK_BYTES, size - start);
    }

    /** Total di atas batas = pakai cara lama, jangan suntik base64. */
    public static boolean shouldUseLegacy(long totalBytes) {
        return totalBytes > MAX_INJECT_BYTES;
    }

    /** Halaman >10 menit tanpa navigasi = basi, sarankan Reload. */
    public static boolean isStalePage(long lastNavigationMs, long nowMs) {
        return lastNavigationMs > 0 && nowMs - lastNavigationMs > STALE_PAGE_MS;
    }

    /** Escape string buat literal JS berpetik satu. */
    public static String jsEscape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': out.append("\\\\"); break;
                case '\'': out.append("\\'"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '<': out.append("\\u003c"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Cari input file terbaik (skor sama dengan UploadFinder v3.5),
     * simpan di window.__mmUpInput, reset penampung. Return
     * "input"/"none". Tidak mengklik apa pun.
     */
    public static final String JS_FIND_INPUT =
            "(function(){"
            + "try{"
            + "var inputs=[].slice.call(document.querySelectorAll('input[type=file]'));"
            + "if(!inputs.length){window.__mmUpInput=null;return 'none';}"
            + "var best=null,bestScore=-1;"
            + "inputs.forEach(function(el){"
            + "var label=((el.getAttribute('aria-label')||'')+' '+(el.id||'')+' '"
            + "+(el.name||'')+' '+(el.className||'')+' '+(el.accept||'')).toLowerCase();"
            + "var score=0;"
            + "if(/upload|unggah/.test(label))score+=4;"
            + "if(/library/.test(label))score+=2;"
            + "if(/file/.test(label))score+=1;"
            + "if(el.multiple)score+=1;"
            + "var r=el.getBoundingClientRect();"
            + "if(r.width>0&&r.height>0)score+=1;"
            + "if(score>bestScore){bestScore=score;best=el;}"
            + "});"
            + "window.__mmUpInput=best;window.__mmUpFiles=[];"
            + "return 'input';"
            + "}catch(e){return 'none';}"
            + "})()";

    /** Mulai satu file di penampung halaman. */
    public static String jsBeginFile(String name, String mime) {
        return "(function(){window.__mmUpFiles=window.__mmUpFiles||[];"
                + "window.__mmUpFiles.push({name:'" + jsEscape(name)
                + "',mime:'" + jsEscape(mime) + "',parts:[]});return 'ok';})()";
    }

    /** Gabungkan bacaan pendek dari provider tanpa menampung satu file penuh. */
    static int readPart(java.io.InputStream input, byte[] buffer) throws java.io.IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int n = input.read(buffer, offset, buffer.length - offset);
            if (n < 0) break;
            if (n == 0) throw new java.io.IOException();
            offset += n;
        }
        return offset;
    }

    static final String JS_CLEAR = "window.__mmUpFiles=[];window.__mmUpInput=null;";

    /** Ubah satu potongan menjadi Blob agar halaman tidak menyimpan semua string base64. */
    public static String jsChunk(String base64) {
        // base64 alfabetnya aman buat literal JS, tidak perlu escape.
        return "(function(){var f=window.__mmUpFiles[window.__mmUpFiles.length-1];"
                + "var bin=atob('" + base64 + "');var bytes=new Uint8Array(bin.length);"
                + "for(var i=0;i<bin.length;i++)bytes[i]=bin.charCodeAt(i);"
                + "f.parts.push(new Blob([bytes]));return 'ok';})()";
    }

    /**
     * Rakit semua file, isi input.files via DataTransfer, tembak
     * input+change. Return "ok:<jumlah>", "none", atau "error:<pesan>".
     */
    public static final String JS_FINISH =
            "(function(){"
            + "try{"
            + "var input=window.__mmUpInput;"
            + "if(!input||!document.contains(input))return 'none';"
            + "var dt=new DataTransfer();"
            + "(window.__mmUpFiles||[]).forEach(function(f){"
            + "dt.items.add(new File(f.parts,f.name,"
            + "{type:f.mime||'application/octet-stream',lastModified:Date.now()}));"
            + "});"
            + "input.files=dt.files;"
            + "input.dispatchEvent(new Event('input',{bubbles:true}));"
            + "input.dispatchEvent(new Event('change',{bubbles:true}));"
            + "var n=dt.files.length;"
            + "return 'ok:'+n;"
            + "}catch(e){return 'error';}"
            + "finally{window.__mmUpFiles=[];window.__mmUpInput=null;}"
            + "})()";
}
