package az.freight.service;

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
    private static final int MAX_FAILED = 5;
    private static final long LOCK_MINUTES = 5;
    private static final String BAD_CREDENTIALS = "E-poçt və ya parol yanlışdır";

    private final StaffUserRepository users;
    private final StaffSessionRepository sessions;
    private final PasswordEncoder encoder;
    private final long sessionHours;
    private final String dummyHash;

    public StaffAuthService(StaffUserRepository users, StaffSessionRepository sessions, PasswordEncoder encoder,
                            @Value("${staff.session-hours:12}") long sessionHours) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.sessionHours = sessionHours;
        this.dummyHash = encoder.encode("dummy-password-for-timing");
    }

    @Transactional(noRollbackFor = ApiException.class)
    public StaffLoginResponse login(StaffLoginRequest req) {
        StaffUser u = users.findByEmail(EmailUtil.normalize(req.getEmail())).orElse(null);
        if (u == null || !u.isActive()) {
            encoder.matches(req.getPassword(), dummyHash);
            throw new ApiException(HttpStatus.UNAUTHORIZED, BAD_CREDENTIALS);
        }
        if (u.getLockedUntil() != null && Instant.now().isBefore(u.getLockedUntil())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Çox sayda uğursuz cəhd oldu. Bir neçə dəqiqədən sonra yenidən cəhd edin");
        }
        if (!encoder.matches(req.getPassword(), u.getPasswordHash())) {
            int failed = u.getFailedAttempts() + 1;
            if (failed >= MAX_FAILED) {
                u.setLockedUntil(Instant.now().plus(Duration.ofMinutes(LOCK_MINUTES)));
                failed = 0;
                log.warn("İşçi hesabı müvəqqəti bloklandı: {}", u.getEmail());
            }
            u.setFailedAttempts(failed);
            users.save(u);
            throw new ApiException(HttpStatus.UNAUTHORIZED, BAD_CREDENTIALS);
        }
        u.setFailedAttempts(0);
        u.setLockedUntil(null);
        users.save(u);

        String token = TokenUtil.newToken();
        StaffSession s = new StaffSession();
        s.setTokenHash(TokenUtil.sha256(token));
        s.setStaffId(u.getId());
        s.setExpiresAt(Instant.now().plus(Duration.ofHours(sessionHours)));
        sessions.save(s);
        return new StaffLoginResponse(token, s.getExpiresAt(), toDto(u));
    }

    /** Tokeni yoxlayır; etibarsızdırsa 401. */
    @Transactional(readOnly = true)
    public StaffUser authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Giriş tələb olunur");
        }
        StaffSession s = sessions.findById(TokenUtil.sha256(token.trim())).orElse(null);
        if (s == null || Instant.now().isAfter(s.getExpiresAt())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Sessiya bitib, yenidən daxil olun");
        }
        StaffUser u = users.findById(s.getStaffId()).orElse(null);
        if (u == null || !u.isActive()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Hesab aktiv deyil");
        }
        return u;
    }

    @Transactional
    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessions.deleteById(TokenUtil.sha256(token.trim()));
        }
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
        d.setFullName(u.getFullName());
        d.setEmail(u.getEmail());
        d.setRole(u.getRole());
        d.setActive(u.isActive());
        d.setCreatedAt(u.getCreatedAt());
        return d;
    }

    @Scheduled(cron = "0 45 * * * *")
    @Transactional
    public void purgeExpiredSessions() {
        int n = sessions.deleteExpired(Instant.now());
        if (n > 0) log.debug("{} köhnə işçi sessiyası silindi", n);
    }
}
