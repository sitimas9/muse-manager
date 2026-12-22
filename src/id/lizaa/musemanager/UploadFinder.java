package id.lizaa.musemanager;

/**
 * Pencari tombol/input upload di halaman muse.ai (v3.5).
 *
 * Di tampilan mobile, halaman File sistem (muse.ai/library/files)
 * tidak menampilkan tombol upload yang kelihatan, jadi toolbar aplikasi
 * menyediakan aksi Upload yang menjalankan JS ini lewat
 * evaluateJavascript (TANPA JS bridge): cari input[type=file] termasuk
 * yang tersembunyi dan klik yang paling relevan; kalau tidak ada,
 * cari tombol/link berlabel upload/unggah dan klik.
 *
 * JS mengembalikan status string: "input", "button", atau "none".
 */
public final class UploadFinder {

    private UploadFinder() {
    }

    /** Hanya origin HTTPS Muse. Nama di path, query, atau userinfo tidak cukup. */
    static boolean isMuseUrl(String url) {
        if (url == null) return false;
        try {
            java.net.URI u = java.net.URI.create(url);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null
                    || u.getRawUserInfo() != null || (u.getPort() != -1 && u.getPort() != 443)) return false;
            String host = u.getHost().toLowerCase(java.util.Locale.ROOT);
            return host.equals("muse.ai") || host.endsWith(".muse.ai");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** True bila URL halaman File sistem/library files. */
    public static boolean isLibraryFilesUrl(String url) {
        return url != null && url.contains("/library/files");
    }

    /** Hint Mode desktop hanya sekali per sesi per akun, dan hanya saat mobile. */
    public static boolean shouldHintDesktop(String url, boolean desktopMode,
                                            boolean alreadyHinted) {
        return isLibraryFilesUrl(url) && !desktopMode && !alreadyHinted;
    }

    /** Skor relevansi label elemen terhadap upload; makin besar makin relevan. */
    public static int labelScore(String label) {
        if (label == null) return 0;
        String s = label.toLowerCase();
        int score = 0;
        if (s.contains("upload")) score += 4;
        if (s.contains("unggah")) score += 4;
        if (s.contains("tambah file")) score += 4;
        if (s.contains("add file")) score += 4;
        if (s.contains("new file")) score += 3;
        if (s.contains("library")) score += 2;
        if (s.contains("file")) score += 1;
        return score;
    }

    public static final String JS =
            "(function(){"
            + "try{"
            + "var inputs=[].slice.call(document.querySelectorAll('input[type=file]'));"
            + "if(inputs.length){"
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
            + "best.click();return 'input';"
            + "}"
            + "var re=/upload|unggah|tambah file|add file|new file/i;"
            + "var els=[].slice.call(document.querySelectorAll("
            + "'button,a,[role=button],[aria-label],[title]'));"
            + "for(var i=0;i<els.length;i++){"
            + "var el=els[i];"
            + "var t=((el.innerText||el.textContent||'')+' '"
            + "+(el.getAttribute('aria-label')||'')+' '"
            + "+(el.getAttribute('title')||'')).trim();"
            + "if(re.test(t)){el.click();return 'button';}"
            + "}"
            + "return 'none';"
            + "}catch(e){return 'none';}"
            + "})()";
}
