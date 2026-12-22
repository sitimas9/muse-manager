package id.lizaa.musemanager;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class AccountTools {
    static List<Account> visible(List<Account> accounts, String query, boolean favoritesOnly) {
        String filter = query.trim().toLowerCase(Locale.ROOT);
        List<Account> result = new ArrayList<>();
        List<Account> others = new ArrayList<>();
        for (Account a : accounts) {
            if (favoritesOnly && !a.favorite) continue;
            if (!filter.isEmpty() && !(a.name + " " + a.group + " " + a.role + " " + a.proxyLabel).toLowerCase(Locale.ROOT).contains(filter)) continue;
            (a.favorite ? result : others).add(a);
        }
        result.addAll(others);
        return result;
    }

    /** Teruskan undangan utuh ke Muse saja. Jangan dekode atau rekam rahasianya. */
    static boolean isInvitation(String raw) {
        if (raw == null || raw.length() > 8192 || raw.indexOf('\\') >= 0) return false;
        try {
            URI u = URI.create(raw);
            return "https".equalsIgnoreCase(u.getScheme())
                    && ("muse.ai".equalsIgnoreCase(u.getRawAuthority())
                        || "www.muse.ai".equalsIgnoreCase(u.getRawAuthority()))
                    && u.getRawFragment() != null && !u.getRawFragment().isEmpty();
        } catch (IllegalArgumentException e) { return false; }
    }
}
