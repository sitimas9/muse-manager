package id.lizaa.musemanager;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.net.URI;

/** Aturan lokal untuk Hub, perizinan, dan antrean prompt. */
final class HubTools {
    static java.util.Map<String,Integer> groupSizes(List<Account> all) {
        java.util.Map<String,Integer> counts = new java.util.LinkedHashMap<>();
        for (Account a : all) counts.put(a.group,counts.getOrDefault(a.group,0) + 1);
        return counts;
    }

    static List<String> groups(List<Account> all) {
        LinkedHashSet<String> groups = new LinkedHashSet<>();
        for (Account a : all) if (!a.group.isEmpty()) groups.add(a.group);
        return new ArrayList<>(groups);
    }

    static List<Account> members(List<Account> all, String group) {
        List<Account> result = new ArrayList<>();
        for (Account a : all) if (group == null || group.equals(a.group)) result.add(a);
        return result;
    }

    static String name(Account a) {
        return a.name + (a.role.isEmpty() ? "" : " · " + a.role)
                + (a.group.isEmpty() ? "" : "  /  " + a.group);
    }

    static String origin(String address) {
        if (address == null) return "";
        try {
            URI uri = URI.create(address);
            String host = uri.getHost();
            if ("https".equalsIgnoreCase(uri.getScheme())
                    && ("muse.ai".equalsIgnoreCase(host) || "www.muse.ai".equalsIgnoreCase(host))
                    && uri.getRawUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)) {
                return "https://" + host.toLowerCase(java.util.Locale.ROOT);
            }
        } catch (IllegalArgumentException ignored) {}
        return "";
    }

    static boolean sameMuse(String page, String request) {
        String top = origin(page);
        return !top.isEmpty() && top.equals(origin(request));
    }

    static boolean canKeep(Account a, boolean multi, boolean ready, boolean sensitive, String url) {
        return a != null && "none".equals(a.proxyType) && multi && ready && !sensitive
                && !origin(url).isEmpty() && url.indexOf('#') < 0;
    }

    static String problem(Exception e) {
        if (e instanceof java.net.SocketTimeoutException) return "Waktu tunggu habis.";
        if (e instanceof java.net.UnknownHostException) return "Nama server tidak ditemukan.";
        if (e instanceof java.net.ConnectException) return "Server menolak koneksi atau tidak terjangkau.";
        if (e instanceof javax.net.ssl.SSLException) return "Verifikasi TLS gagal.";
        String message = String.valueOf(e.getMessage());
        if (message.contains("407") || message.contains("username/password ditolak"))
            return "Autentikasi ditolak. Periksa username dan kata sandi.";
        if (message.contains("CONNECT")) return "Proxy menolak koneksi ke tujuan.";
        return "Periksa jenis proxy, alamat, port, dan jaringan.";
    }

    static final class Queue {
        final ArrayList<Account> targets = new ArrayList<>();
        final String prompt;
        int at, sent, skipped;
        boolean stopped;
        Queue(List<Account> selected, String text) {
            LinkedHashSet<String> unique = new LinkedHashSet<>();
            for (Account a : selected) if (unique.add(a.id)) targets.add(a);
            if (targets.isEmpty() || text.trim().isEmpty() || text.length() > 8000)
                throw new IllegalArgumentException();
            prompt = text;
        }
        Account current() { return stopped || at >= targets.size() ? null : targets.get(at); }
        boolean advance(Account expected, boolean send) {
            if (expected == null || current() != expected) return false;
            if (send) sent++; else skipped++;
            at++;
            return true;
        }
        String progress() {
            return Math.min(at + 1, targets.size()) + "/" + targets.size()
                    + "  ·  " + sent + " dikirim  ·  " + skipped + " dilewati";
        }
    }

    // Tidak mengirim pesan. Pengguna meninjau draf dan menekan Kirim di Muse.
    static String draft(String prompt) {
        return "(function(){try{"
                + "if(!['https://muse.ai','https://www.muse.ai'].includes(location.origin))return 'origin';"
                + "const fields=Array.from(document.querySelectorAll('textarea,[contenteditable=true]'))"
                + ".filter(x=>x.getClientRects().length&&!x.disabled&&!x.readOnly"
                + "&&!x.closest('[role=dialog],dialog,form[action*=login]'));"
                + "if(fields.length!==1)return 'missing';const el=fields[0];"
                + "if((el.value||el.textContent||'').trim())return 'occupied';"
                + "const text='" + UploadInjector.jsEscape(prompt) + "';"
                + "el.focus();if(el.tagName==='TEXTAREA'){"
                + "Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(el,text);"
                + "}else if(el.isContentEditable){el.textContent=text;}else return 'missing';"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));window.__mmDraftField=el;return 'ok';"
                + "}catch(e){return 'failed';}})()";
    }

    /** Setelah konfirmasi, batasi aksi ke draf yang masih sama di editor asal. */
    static String send(String prompt) {
        return "(function(){try{"
                + "if(!['https://muse.ai','https://www.muse.ai'].includes(location.origin))return 'origin';"
                + "const el=window.__mmDraftField;delete window.__mmDraftField;"
                + "if(!el||!document.contains(el)||!el.getClientRects().length)return 'missing';"
                + "const value=el.tagName==='TEXTAREA'?el.value:el.textContent;"
                + "if(value!=='" + UploadInjector.jsEscape(prompt) + "')return 'changed';"
                + "const box=el.closest('form')||el.parentElement;"
                + "if(!box||box===document.body)return 'missing';"
                + "const matches=Array.from(box.querySelectorAll('button')).filter(b=>"
                + "!b.disabled&&b.getAttribute('aria-disabled')!=='true'&&b.getClientRects().length&&"
                + "/^(send|send message|kirim|kirim pesan)$/i.test((b.getAttribute('aria-label')"
                + "||b.title||b.textContent||'').trim()));"
                + "if(matches.length!==1)return 'missing';matches[0].click();return 'clicked';"
                + "}catch(e){return 'failed';}})()";
    }
}
