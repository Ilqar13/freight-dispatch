package az.freight.config;

import az.freight.exception.ApiException;
import az.freight.util.ClientIp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * IP üzrə sabit pəncərəli limit: giriş (dəqiqədə N) və qeydiyyat (saatda N).
 * Hesab üzrə bloklamanı (5 səhv → 5 dəq) tamamlayır: o, bir hesaba hücumu, bu isə bir IP-dən çox hesaba hücumu dayandırır.
 * Yaddaşdadır, yəni bir instans üçündür; bir neçə instansda Redis lazımdır (docs/roadmap.md).
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    static final String LOGIN = "login";
    static final String REGISTER = "register";

    private final boolean enabled;
    private final int loginPerMinute;
    private final int registerPerHour;
    private final Set<String> trustedProxies;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimitInterceptor(@Value("${rate-limit.enabled:true}") boolean enabled,
                                @Value("${rate-limit.login-per-minute:10}") int loginPerMinute,
                                @Value("${rate-limit.register-per-hour:5}") int registerPerHour,
                                @Value("${rate-limit.trusted-proxies:}") String trustedProxies) {
        this.enabled = enabled;
        this.loginPerMinute = loginPerMinute;
        this.registerPerHour = registerPerHour;
        this.trustedProxies = Arrays.stream(trustedProxies.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).map(ClientIp::clean).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!enabled || !HttpMethod.POST.matches(request.getMethod())) return true;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String bucket = path.endsWith("/register") ? REGISTER : LOGIN;
        int limit = REGISTER.equals(bucket) ? registerPerHour : loginPerMinute;
        long windowMs = REGISTER.equals(bucket) ? Duration.ofHours(1).toMillis() : Duration.ofMinutes(1).toMillis();

        String key = bucket + "|" + ClientIp.of(request, trustedProxies);
        long now = System.currentTimeMillis();
        Window w = windows.compute(key, (k, old) -> old == null || now - old.start >= windowMs ? new Window(now) : old);
        int count = w.hit();
        if (count > limit) {
            long retry = Math.max(1, (w.start + windowMs - now) / 1000);
            response.setHeader("Retry-After", String.valueOf(retry));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Çox sayda cəhd. " + (retry > 90 ? (retry / 60) + " dəqiqə" : retry + " saniyə") + " sonra yenidən yoxlayın");
        }
        return true;
    }

    /** Köhnə pəncərələri silir ki, yaddaş böyüməsin. */
    @Scheduled(fixedDelay = 10, timeUnit = java.util.concurrent.TimeUnit.MINUTES)
    void purge() {
        long now = System.currentTimeMillis();
        windows.entrySet().removeIf(e -> now - e.getValue().start > Duration.ofHours(1).toMillis());
    }

    /** Testlər üçün. */
    public void reset() {
        windows.clear();
    }

    private static final class Window {
        final long start;
        private int count;

        Window(long start) {
            this.start = start;
        }

        synchronized int hit() {
            return ++count;
        }
    }
}
