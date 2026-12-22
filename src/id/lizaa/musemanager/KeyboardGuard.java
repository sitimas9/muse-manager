package id.lizaa.musemanager;

/**
 * Logika penjaga keyboard (v3.8, perbaikan v3.7 yang terlalu agresif:
 * keyboard jadi tidak pernah muncul).
 *
 * Prinsip baru: penjaga hanya menahan AUTOFOCUS halaman di awal muat.
 * Begitu pengguna menyentuh halaman sekali saja, fokus kolom ketik
 * tidak pernah di-blur lagi — SPA yang me-render ulang kolom chat
 * setelah tap, kolom contenteditable role=textbox, dan klik kursor
 * mouse virtual semuanya harus bisa membuka keyboard.
 *
 * Kelas ini murni (tanpa Android) supaya keputusannya bisa dites.
 */
public final class KeyboardGuard {

    /** Jendela anti-autofocus setelah halaman selesai dimuat. */
    public static final long AUTOFOCUS_WINDOW_MS = 2000;

    /** Fokus editable semuda ini tidak boleh diganggu tap luar. */
    public static final long RECENT_FOCUS_MS = 1000;

    /**
     * Selector kolom ketik, sengaja luas: kolom chat muse.ai bisa
     * berupa div contenteditable / role=textbox, bukan input/textarea.
     */
    public static final String EDITABLE_SELECTOR =
            "input,textarea,select,[contenteditable],[role=textbox],"
            + "[role=searchbox]";

    private KeyboardGuard() {}

    /**
     * Apakah fokus ke kolom ketik boleh di-blur?
     * Kunci keyboard nyala = selalu (itu memang gunanya).
     * Selain itu hanya autofocus awal: belum ada gestur pengguna sama
     * sekali dan halaman baru saja selesai dimuat (<2 detik).
     * Setelah pengguna tap di mana pun, tidak pernah blur lagi.
     */
    public static boolean shouldBlurFocus(boolean locked,
                                          long msSincePageLoad,
                                          boolean userGestured) {
        if (locked) return true;
        if (userGestured) return false;
        return msSincePageLoad >= 0 && msSincePageLoad < AUTOFOCUS_WINDOW_MS;
    }

    /**
     * Apakah tap di luar kolom ketik boleh menutup keyboard?
     * Hanya bila keyboard memang sedang tampil dan tidak ada kolom
     * ketik yang baru saja menerima fokus (<1 detik, mis. tap yang
     * sama baru saja memfokuskannya tapi elementFromPoint meleset).
     * Tap di kolom ketik tidak pernah menutup. Kunci nyala = selalu.
     */
    public static boolean shouldHideOnTapOutside(boolean locked,
                                                 boolean tapEditable,
                                                 boolean imeVisible,
                                                 long msSinceEditableFocus) {
        if (locked) return true;
        if (tapEditable) return false;
        if (!imeVisible) return false;
        return msSinceEditableFocus < 0
                || msSinceEditableFocus >= RECENT_FOCUS_MS;
    }

    /**
     * JS penjaga, disuntik tiap halaman selesai dimuat (tanpa JS
     * bridge). Inisialisasi sekali per dokumen: suntikan ulang (mis.
     * habis toggle kunci) hanya memperbarui flag kunci, tidak
     * mengulang jendela anti-autofocus dan tidak menghapus catatan
     * gestur pengguna.
     */
    public static String guardJs(boolean locked) {
        return "(function(){"
                + "window.__mmKbLock=" + (locked ? "true" : "false") + ";"
                + "if(window.__mmKbGuard)return;window.__mmKbGuard=true;"
                + "window.__mmLoadedAt=Date.now();"
                + "window.__mmGestured=false;"
                + "window.__mmFocusAt=0;"
                + "var ED='" + EDITABLE_SELECTOR + "';"
                + "function editable(el){"
                + "return !!(el&&el.closest&&el.closest(ED));}"
                + "function gesture(){window.__mmGestured=true;}"
                + "document.addEventListener('pointerdown',gesture,true);"
                + "document.addEventListener('touchstart',gesture,true);"
                + "document.addEventListener('focusin',function(e){"
                + "if(!editable(e.target))return;"
                + "window.__mmFocusAt=Date.now();"
                + "window.__mmLastEditable=e.target;"
                + "var blur=window.__mmKbLock||(!window.__mmGestured"
                + "&&(Date.now()-window.__mmLoadedAt<"
                + AUTOFOCUS_WINDOW_MS + "));"
                + "if(blur){var t=e.target;"
                + "setTimeout(function(){"
                + "if(document.activeElement===t)t.blur();},0);}"
                + "},true);"
                // Autofocus yang sudah terlanjur fokus sebelum penjaga
                // terpasang: blur sekali ini saja (awal muat, belum ada
                // gestur yang tercatat). Tap berikutnya bebas.
                + "var ae=document.activeElement;"
                + "if(ae&&editable(ae))ae.blur();"
                + "})()";
    }

    /**
     * JS paksa tampilkan keyboard: fokuskan kolom ketik terakhir yang
     * pernah fokus, atau kolom ketik pertama yang kelihatan. Balik
     * 'ok' bila ada yang difokuskan, 'none' bila tidak ketemu.
     * Sekalian menandai gestur pengguna supaya penjaga tidak ikut
     * campur.
     */
    public static String forceFocusJs() {
        return "(function(){"
                + "window.__mmGestured=true;"
                + "var ED='" + EDITABLE_SELECTOR + "';"
                + "var el=window.__mmLastEditable;"
                + "if(!el||!document.contains(el))el=null;"
                + "if(!el){var all=document.querySelectorAll(ED);"
                + "for(var i=0;i<all.length;i++){var r=all[i]"
                + ".getBoundingClientRect();"
                + "if(r.width>0&&r.height>0){el=all[i];break;}}}"
                + "if(!el)return 'none';"
                + "el.scrollIntoView({block:'center'});"
                + "el.focus();"
                + "window.__mmFocusAt=Date.now();"
                + "window.__mmLastEditable=el;"
                + "return 'ok';})()";
    }

    /**
     * JS tanya elemen di titik tap: balik 'editable' bila titiknya di
     * kolom ketik, 'recent' bila bukan tapi ada kolom ketik yang baru
     * fokus <1 detik lalu, selain itu 'outside'. Koordinat view
     * dikonversi ke CSS di dalam JS (rasio innerWidth/lebar view).
     */
    public static String tapProbeJs(float viewX, float viewY,
                                    int viewW, int viewH) {
        return "(function(){"
                + "var el=document.elementFromPoint("
                + viewX + "*window.innerWidth/" + Math.max(1, viewW) + ","
                + viewY + "*window.innerHeight/" + Math.max(1, viewH) + ");"
                + "var ED='" + EDITABLE_SELECTOR + "';"
                + "if(el&&el.closest&&el.closest(ED))return 'editable';"
                + "var fa=window.__mmFocusAt||0;"
                + "if(fa&&(Date.now()-fa<" + RECENT_FOCUS_MS + "))"
                + "return 'recent';"
                + "return 'outside';})()";
    }
}
