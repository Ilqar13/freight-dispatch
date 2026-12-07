package az.freight.util;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Müştərinin IP ünvanı. X-Forwarded-For-a yalnız sorğu etibarlı proxy-dən (məs. nginx) gəlibsə inanılır,
 * yoxsa istənilən şəxs başlığı saxtalaşdırıb limitdən yayına bilər.
 */
public final class ClientIp {
    private static final Pattern IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:]{2,39}$");

    private ClientIp() {}

    public static String of(HttpServletRequest req, Set<String> trustedProxies) {
        String remote = clean(req.getRemoteAddr());
        if (trustedProxies.isEmpty() || !trustedProxies.contains(remote)) {
            return remote;
        }
        String xff = req.getHeader("X-Forwarded-For");
        if (xff == null || xff.isBlank()) return remote;
        // Sağdan sola: etibarlı proxy olmayan ilk ünvan müştəridir
        String[] parts = xff.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            String ip = clean(parts[i]);
            if (!trustedProxies.contains(ip)) return ip;
        }
        return remote;
    }

    /** Yalnız düzgün IPv4/IPv6; qalan hər şey "unknown" (başlıqdan gələn zibil açar kimi saxlanmasın). */
    public static String clean(String raw) {
        if (raw == null) return "unknown";
        String s = raw.trim();
        if (IPV4.matcher(s).matches()) return s;
        if (IPV6.matcher(s).matches() && s.contains(":")) return s.toLowerCase();
        return "unknown";
    }
}
