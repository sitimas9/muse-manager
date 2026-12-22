package id.lizaa.musemanager;

import java.util.HashMap;
import java.util.Map;

/**
 * Tes kebocoran + samakan zona waktu/bahasa dengan negara proxy (v3.11),
 * diadopsi dari referensi Muse Deck (20 Des 2026).
 *
 * Jujur soal batasnya: penyamaran ini level JavaScript di halaman
 * (Intl/navigator/Date). Server tetap melihat negara dari IP keluar;
 * tujuannya bikin sinyal halaman SELARAS dengan IP proxy, bukan
 * menyembunyikan IP. GPS + WebRTC diblokir supaya tidak membocorkan
 * lokasi/IP asli di luar jalur proxy.
 *
 * Logika murni + string JS, tanpa JS bridge, bisa dites unit.
 */
public class LeakGuard {

    /** Profil zona waktu + bahasa buat satu negara. */
    public static class Profile {
        public final String timezone;
        public final String locale;
        /** "manual" | kode negara | "" bila tidak diketahui. */
        public final String source;

        Profile(String timezone, String locale, String source) {
            this.timezone = timezone;
            this.locale = locale;
            this.source = source;
        }

        public boolean known() {
            return timezone != null && !timezone.isEmpty();
        }
    }

    private static final Map<String, String[]> COUNTRY = new HashMap<>();
    static {
        // kode -> {zona waktu, bahasa} — negara proxy yang umum dipakai.
        COUNTRY.put("US", new String[]{"America/New_York", "en-US"});
        COUNTRY.put("SG", new String[]{"Asia/Singapore", "en-SG"});
        COUNTRY.put("DE", new String[]{"Europe/Berlin", "de-DE"});
        COUNTRY.put("GB", new String[]{"Europe/London", "en-GB"});
        COUNTRY.put("NL", new String[]{"Europe/Amsterdam", "nl-NL"});
        COUNTRY.put("JP", new String[]{"Asia/Tokyo", "ja-JP"});
        COUNTRY.put("AU", new String[]{"Australia/Sydney", "en-AU"});
        COUNTRY.put("CA", new String[]{"America/Toronto", "en-CA"});
        COUNTRY.put("FR", new String[]{"Europe/Paris", "fr-FR"});
        COUNTRY.put("ID", new String[]{"Asia/Jakarta", "id-ID"});
        COUNTRY.put("MY", new String[]{"Asia/Kuala_Lumpur", "ms-MY"});
        COUNTRY.put("HK", new String[]{"Asia/Hong_Kong", "zh-HK"});
        COUNTRY.put("KR", new String[]{"Asia/Seoul", "ko-KR"});
        COUNTRY.put("IN", new String[]{"Asia/Kolkata", "en-IN"});
        COUNTRY.put("CH", new String[]{"Europe/Zurich", "de-CH"});
        COUNTRY.put("SE", new String[]{"Europe/Stockholm", "sv-SE"});
        COUNTRY.put("ES", new String[]{"Europe/Madrid", "es-ES"});
        COUNTRY.put("IT", new String[]{"Europe/Rome", "it-IT"});
        COUNTRY.put("BR", new String[]{"America/Sao_Paulo", "pt-BR"});
        COUNTRY.put("AE", new String[]{"Asia/Dubai", "ar-AE"});
    }

    /** Profil dari kode negara hasil Cek IP; null bila tidak dikenal. */
    public static Profile forCountry(String countryCode) {
        if (countryCode == null) return null;
        String[] v = COUNTRY.get(countryCode.trim().toUpperCase());
        if (v == null) return null;
        return new Profile(v[0], v[1], countryCode.trim().toUpperCase());
    }

    /**
     * Profil efektif akun: isian manual menang, lalu negara proxy
     * terakhir dari Cek IP. Null bila dua-duanya tidak ada.
     */
    public static Profile resolve(String manualTimezone, String manualLocale,
                                  String countryCode) {
        Profile base = forCountry(countryCode);
        String tz = cleanTimezone(manualTimezone);
        String loc = cleanLocale(manualLocale);
        if (tz != null || loc != null) {
            return new Profile(
                    tz != null ? tz : (base != null ? base.timezone : ""),
                    loc != null ? loc : (base != null ? base.locale : ""),
                    "manual");
        }
        return base;
    }

    /** Zona waktu valid bentuk IANA sederhana; null bila tidak valid/kosong. */
    public static String cleanTimezone(String tz) {
        if (tz == null) return null;
        String t = tz.trim();
        if (t.isEmpty() || t.length() > 64) return null;
        if (!t.matches("[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+){0,2}")) return null;
        return t;
    }

    /** Locale valid bentuk en-US / id / zh-Hant-TW; null bila tidak valid. */
    public static String cleanLocale(String locale) {
        if (locale == null) return null;
        String l = locale.trim().replace('_', '-');
        if (l.isEmpty() || l.length() > 35) return null;
        if (!l.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")) return null;
        return l;
    }

    private static String jsString(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /**
     * JS penyamaran zona waktu + bahasa (level halaman). Idempoten:
     * suntik ulang dengan profil baru mengganti nilai, pembungkus
     * Intl/Date hanya dipasang sekali.
     */
    public static String spoofJs(Profile p) {
        if (p == null || !p.known()) return "";
        String tz = jsString(p.timezone);
        String loc = jsString(p.locale == null ? "" : p.locale);
        return "(function(){try{"
                + "window.__mmTz=" + tz + ";window.__mmLang=" + loc + ";"
                // navigator.language(s)
                + "try{Object.defineProperty(navigator,'language',"
                + "{get:function(){return window.__mmLang;},configurable:true});"
                + "Object.defineProperty(navigator,'languages',"
                + "{get:function(){return [window.__mmLang];},configurable:true});}catch(e){}"
                // Intl.DateTimeFormat: default locale + timeZone profil
                + "if(!window.__mmIntlWrapped){window.__mmIntlWrapped=true;"
                + "var Orig=Intl.DateTimeFormat;"
                + "var Wrapped=function(locales,options){"
                + "options=Object.assign({},options||{});"
                + "if(!options.timeZone)options.timeZone=window.__mmTz;"
                + "return new Orig(locales||window.__mmLang,options);};"
                + "Wrapped.prototype=Orig.prototype;"
                + "Wrapped.supportedLocalesOf=Orig.supportedLocalesOf.bind(Orig);"
                + "Intl.DateTimeFormat=Wrapped;}"
                // Date.getTimezoneOffset mengikuti zona profil (best-effort)
                + "if(!window.__mmDateWrapped){window.__mmDateWrapped=true;"
                + "Date.prototype.getTimezoneOffset=function(){try{"
                + "var parts=new Intl.DateTimeFormat('en-US',{timeZone:window.__mmTz,"
                + "hourCycle:'h23',year:'numeric',month:'2-digit',day:'2-digit',"
                + "hour:'2-digit',minute:'2-digit',second:'2-digit'})"
                + ".formatToParts(this);var m={};"
                + "parts.forEach(function(x){m[x.type]=x.value;});"
                + "var asUtc=Date.UTC(+m.year,+m.month-1,+m.day,+m.hour%24,"
                + "+m.minute,+m.second);"
                + "return Math.round((this.getTime()-asUtc)/60000);"
                + "}catch(e){return 0;}};}"
                + "}catch(e){}})()";
    }

    /**
     * JS pemblokir kebocoran: GPS selalu error, WebRTC dimatikan
     * (konstruktor diganti stub yang melempar), supaya halaman tidak
     * bisa mengambil lokasi/IP asli di luar jalur proxy.
     */
    public static final String BLOCK_JS = "(function(){try{"
            + "var deny=function(ok,err){if(err)setTimeout(function(){"
            + "err({code:1,message:'Diblokir Muse Manager',"
            + "PERMISSION_DENIED:1,POSITION_UNAVAILABLE:2,TIMEOUT:3});},0);};"
            + "try{Object.defineProperty(navigator,'geolocation',{value:{"
            + "getCurrentPosition:deny,watchPosition:function(o,e){deny(o,e);return 0;},"
            + "clearWatch:function(){}},configurable:true});}catch(e){}"
            + "var NoRtc=function(){throw new Error('WebRTC diblokir Muse Manager');};"
            + "try{window.RTCPeerConnection=NoRtc;}catch(e){}"
            + "try{window.webkitRTCPeerConnection=NoRtc;}catch(e){}"
            + "try{window.RTCDataChannel=undefined;}catch(e){}"
            + "window.__mmLeakBlocked=true;"
            + "}catch(e){}})()";

    /** JS probe buat panel tes: nilai yang dilihat halaman sekarang. */
    public static final String PROBE_JS = "(function(){try{return JSON.stringify({"
            + "tz:(Intl.DateTimeFormat().resolvedOptions().timeZone||''),"
            + "lang:(navigator.language||''),"
            + "langs:(navigator.languages||[]).join(','),"
            + "offset:new Date().getTimezoneOffset(),"
            + "blocked:!!window.__mmLeakBlocked});"
            + "}catch(e){return JSON.stringify({error:String(e)});}})()";

    /**
     * Kesimpulan panel: selaras bila zona waktu + bahasa halaman cocok
     * profil negara proxy. Bahasa cukup cocok awalan (en vs en-US).
     */
    public static boolean aligned(Profile expected, String pageTimezone,
                                  String pageLanguage) {
        if (expected == null || !expected.known()) return false;
        if (pageTimezone == null || !expected.timezone.equals(pageTimezone)) return false;
        if (expected.locale == null || expected.locale.isEmpty()) return true;
        if (pageLanguage == null || pageLanguage.isEmpty()) return false;
        String want = expected.locale.toLowerCase();
        String got = pageLanguage.toLowerCase();
        return got.equals(want) || got.startsWith(want.split("-")[0] + "-")
                || want.startsWith(got + "-");
    }
}
