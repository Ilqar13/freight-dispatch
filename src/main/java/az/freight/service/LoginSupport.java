package az.freight.service;

import az.freight.entity.LoginLockable;
import az.freight.exception.ApiException;
import az.freight.util.TokenUtil;
import java.time.Duration;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * İşçi, müştəri və sürücü girişinin ortaq hissəsi: parol/PİN yoxlaması, 5 uğursuz cəhd = 5 dəqiqə blok,
 * mövcud olmayan hesabda da eyni müddətli yoxlama (istifadəçi sayma hücumu), token yaratma və yoxlama.
 * Sessiya cədvəlləri ayrıdır, ona görə saxlama hər servisin özündədir.
 */
@Component
public class LoginSupport {

    static final int MAX_FAILED = 5;
    static final Duration LOCK = Duration.ofMinutes(5);

    private final PasswordEncoder encoder;
    private final String dummyHash;

    public LoginSupport(PasswordEncoder encoder) {
        this.encoder = encoder;
        this.dummyHash = encoder.encode("dummy-secret-for-timing");
    }

    /**
     * Hesab tapılmayıbsa (və ya aktiv deyilsə) {@code account = null} verin: eyni müddət gözlənilir və 401 atılır.
     * Səhv sirdə sayğac bazada atomik artır (çağıran {@code noRollbackFor = ApiException.class} işlətməlidir).
     * {@code onLocked} — blok bu cəhddə başlayanda (log üçün), null ola bilər.
     *
     * @return yoxlanmış hesab (heç vaxt null deyil: null hesabda 401 atılır)
     */
    public <T extends LoginLockable> T verify(T account, String secret, String storedHash, String badCredentials,
                                              LoginCounter counter, Runnable onLocked) {
        if (account == null) {
            encoder.matches(secret == null ? "" : secret, dummyHash);
            throw new ApiException(HttpStatus.UNAUTHORIZED, badCredentials);
        }
        if (account.getLockedUntil() != null && Instant.now().isBefore(account.getLockedUntil())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Çox sayda uğursuz cəhd oldu. Bir neçə dəqiqədən sonra yenidən cəhd edin");
        }
        if (secret == null || storedHash == null || !encoder.matches(secret, storedHash)) {
            fail(account, badCredentials, counter, onLocked);
        }
        return account;
    }

    /**
     * Uğursuz cəhd (səhv parol və ya səhv 2FA kodu): sayğac bazada +1, limitə çatanda blok; həmişə 401 atır.
     * Java-da "oxu, +1, yaz" edilmir — eyni anda gələn cəhdlər itmir.
     */
    public void fail(LoginLockable account, String message, LoginCounter counter, Runnable onLocked) {
        Long id = account.getId();
        if (id != null) {
            counter.increment().applyAsInt(id);
            if (counter.lockIfReached().apply(id, MAX_FAILED, Instant.now().plus(LOCK)) > 0 && onLocked != null) {
                onLocked.run();
            }
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, message);
    }

    /** Uğurlu girişdən sonra sayğacı sıfırlayır (lazım olanda; versiya artmır). */
    public void succeeded(LoginLockable account, LoginCounter counter) {
        if (account.getId() != null && (account.getFailedAttempts() != 0 || account.getLockedUntil() != null)) {
            counter.reset().applyAsInt(account.getId());
        }
    }

    /** Yeni token: müştəriyə {@code token}, bazaya {@code hash}. */
    public Issued issue(long hours) {
        String token = TokenUtil.newToken();
        return new Issued(token, TokenUtil.sha256(token), Instant.now().plus(Duration.ofHours(hours)));
    }

    public record Issued(String token, String hash, Instant expiresAt) { }

    /** Başlıqdakı tokenin hash-i; boşdursa 401. */
    public String hashOf(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Giriş tələb olunur");
        }
        return TokenUtil.sha256(token.trim());
    }

    /** Sessiya tapılmayıbsa və ya vaxtı keçibsə 401. */
    public void requireAlive(Instant expiresAt) {
        if (expiresAt == null || Instant.now().isAfter(expiresAt)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Sessiya bitib, yenidən daxil olun");
        }
    }

    /**
     * Sessiya tapılmayıbsa və ya vaxtı keçibsə 401; əks halda sessiyanın özünü qaytarır (heç vaxt null deyil).
     */
    public <S> S requireAlive(S session, java.util.function.Function<S, Instant> expiresAt) {
        requireAlive(session == null ? null : expiresAt.apply(session));
        return session;
    }

    /** Logout üçün: token boşdursa null. */
    public static String hashOrNull(String token) {
        return token == null || token.isBlank() ? null : TokenUtil.sha256(token.trim());
    }
}
