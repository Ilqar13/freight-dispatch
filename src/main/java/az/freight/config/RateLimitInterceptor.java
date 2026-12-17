package az.freight.config;

import az.freight.exception.ApiException;
import az.freight.scale.HitCounter;
import az.freight.util.ClientIp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * IP üzrə sabit pəncərəli limit: giriş (dəqiqədə N) və qeydiyyat (saatda N).
 * Hesab üzrə bloklamanı (5 səhv → 5 dəq) tamamlayır: o, bir hesaba hücumu, bu isə bir IP-dən çox hesaba hücumu dayandırır.
 * Sayğac {@link HitCounter}: tək instansda yaddaş, app.redis.enabled=true olanda Redis (bütün instanslar ortaq).
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    static final String LOGIN = "login";
    static final String REGISTER = "register";
    static final String FORGOT = "forgot";

    private final boolean enabled;
    private final int loginPerMinute;
    private final int registerPerHour;
    private final Set<String> trustedProxies;
    private final HitCounter counter;

    public RateLimitInterceptor(@Value("${rate-limit.enabled:true}") boolean enabled,
                                @Value("${rate-limit.login-per-minute:10}") int loginPerMinute,
                                @Value("${rate-limit.register-per-hour:5}") int registerPerHour,
                                @Value("${rate-limit.trusted-proxies:}") String trustedProxies,
                                HitCounter counter) {
        this.counter = counter;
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
        // Qeydiyyat və "parolu unutdum" (e-poçt göndərir) saatlıq, giriş və parol təyini dəqiqəlik limitdədir
        String bucket = path.endsWith("/register") ? REGISTER : path.endsWith("/forgot") ? FORGOT : LOGIN;
        boolean hourly = REGISTER.equals(bucket) || FORGOT.equals(bucket);
        int limit = hourly ? registerPerHour : loginPerMinute;
        long windowMs = hourly ? Duration.ofHours(1).toMillis() : Duration.ofMinutes(1).toMillis();

        String key = "rl:" + bucket + "|" + ClientIp.of(request, trustedProxies);
        Duration window = Duration.ofMillis(windowMs);
        long count = counter.hit(key, window);
        if (count > limit) {
            long retry = counter.secondsLeft(key, window);
            response.setHeader("Retry-After", String.valueOf(retry));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Çox sayda cəhd. " + (retry > 90 ? (retry / 60) + " dəqiqə" : retry + " saniyə") + " sonra yenidən yoxlayın");
        }
        return true;
    }

    /** Testlər üçün. */
    public void reset() {
        counter.reset();
    }
}
