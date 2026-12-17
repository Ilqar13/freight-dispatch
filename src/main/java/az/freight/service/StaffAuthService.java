package az.freight.service;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import az.freight.dto.ChangePasswordDto;
import az.freight.dto.StaffDto;
import az.freight.dto.StaffLoginRequest;
import az.freight.dto.StaffLoginResponse;
import az.freight.entity.StaffSession;
import az.freight.entity.StaffUser;
import az.freight.exception.ApiException;
import az.freight.repository.StaffSessionRepository;
import az.freight.repository.StaffUserRepository;
import az.freight.util.EmailUtil;
import az.freight.util.TokenUtil;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dispetçer tətbiqinə giriş: e-poçt + parol. Token təsadüfidir, bazada yalnız SHA-256 hash-i saxlanır.
 * 5 uğursuz cəhddən sonra hesab 5 dəqiqə bloklanır.
 */
@Service
public class StaffAuthService {

    private static final Logger log = LoggerFactory.getLogger(StaffAuthService.class);
    private static final String BAD_CREDENTIALS = "E-poçt və ya parol yanlışdır";
    /** Frontend bu cavabda (HTTP 428) kod sahəsini göstərir. */
    public static final String TWO_FACTOR_REQUIRED = "Autentifikator tətbiqindəki 6 rəqəmli kodu daxil edin";

    private final StaffUserRepository users;
    private final StaffSessionRepository sessions;
    private final PasswordEncoder encoder;
    private final LoginSupport login;
    private final StaffTwoFactorService twoFactor;
    private final long sessionHours;

    public StaffAuthService(StaffUserRepository users, StaffSessionRepository sessions, PasswordEncoder encoder,
                            LoginSupport login, StaffTwoFactorService twoFactor, @Value("${staff.session-hours:12}") long sessionHours) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.login = login;
        this.twoFactor = twoFactor;
        this.sessionHours = sessionHours;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public StaffLoginResponse login(StaffLoginRequest req) {
        StaffUser found = users.findByEmail(EmailUtil.normalize(req.getEmail())).orElse(null);
        StaffUser active = found != null && found.isActive() ? found : null;
        String email = active == null ? null : active.getEmail();
        Runnable onLocked = () -> log.warn("İşçi hesabı müvəqqəti bloklandı: {}", email);
        StaffUser u = login.verify(active, req.getPassword(), active == null ? null : active.getPasswordHash(),
                BAD_CREDENTIALS, counter(), onLocked);
        if (u.isTotpEnabled()) {
            // Parol düzdür, amma 2FA kodu da lazımdır. Kod yoxdursa 428: tətbiq kod sahəsini göstərir (sayğac artmır)
            if (req.getCode() == null || req.getCode().isBlank()) {
                throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, TWO_FACTOR_REQUIRED);
            }
            long step = twoFactor.verify(u, req.getCode());
            if (step < 0) login.fail(u, "Təsdiq kodu yanlışdır və ya vaxtı keçib", counter(), onLocked);
            u.setTotpLastStep(step);
        }
        login.succeeded(u, counter());

        LoginSupport.Issued t = login.issue(sessionHours);
        StaffSession s = new StaffSession();
        s.setTokenHash(t.hash());
        s.setStaffId(u.getId());
        s.setExpiresAt(t.expiresAt());
        sessions.save(s);
        return new StaffLoginResponse(t.token(), s.getExpiresAt(), toDto(u));
    }

    /** Tokeni yoxlayır; etibarsızdırsa 401. */
    @Transactional(readOnly = true)
    public StaffUser authenticate(String token) {
        StaffSession s = login.requireAlive(sessions.findById(login.hashOf(token)).orElse(null),
                StaffSession::getExpiresAt);
        StaffUser u = users.findById(s.getStaffId()).orElse(null);
        if (u == null || !u.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Hesab aktiv deyil");
        }
        return u;
    }

    @Transactional
    public void logout(String token) {
        String hash = LoginSupport.hashOrNull(token);
        if (hash != null) sessions.deleteById(hash);
    }

    /** Öz parolunu dəyişmək; digər sessiyalar bağlanır. */
    @Transactional
    public void changePassword(StaffUser current, ChangePasswordDto dto, String keepToken) {
        StaffUser u = users.findById(current.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Hesab tapılmadı"));
        if (!encoder.matches(dto.getCurrentPassword(), u.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Köhnə parol yanlışdır");
        }
        u.setPasswordHash(encoder.encode(dto.getNewPassword()));
        users.save(u);
        sessions.deleteByStaff(u.getId());
        if (keepToken != null && !keepToken.isBlank()) {
            StaffSession s = new StaffSession();
            s.setTokenHash(TokenUtil.sha256(keepToken.trim()));
            s.setStaffId(u.getId());
            s.setExpiresAt(Instant.now().plus(Duration.ofHours(sessionHours)));
            sessions.save(s);
        }
    }

    public static StaffDto toDto(StaffUser u) {
        StaffDto d = new StaffDto();
        d.setId(u.getId());
        d.setVersion(u.getVersion());
        d.setFullName(u.getFullName());
        d.setEmail(u.getEmail());
        d.setRole(u.getRole());
        d.setActive(u.isActive());
        d.setCreatedAt(u.getCreatedAt());
        d.setTwoFactorEnabled(u.isTotpEnabled());
        return d;
    }

    @SchedulerLock(name = "staff-sessions-purge", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @Scheduled(cron = "0 45 * * * *")
    @Transactional
    public void purgeExpiredSessions() {
        int n = sessions.deleteExpired(Instant.now());
        if (n > 0) log.debug("{} köhnə işçi sessiyası silindi", n);
    }

    /** Uğursuz giriş sayğacı bazada atomik yenilənir (LoginCounter). */
    private LoginCounter counter() {
        return new LoginCounter(users::incrementFailedAttempts, users::lockIfReached, users::resetFailedAttempts);
    }
}
