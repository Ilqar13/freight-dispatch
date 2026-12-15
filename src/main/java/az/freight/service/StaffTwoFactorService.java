package az.freight.service;

import az.freight.entity.StaffUser;
import az.freight.exception.ApiException;
import az.freight.repository.StaffSessionRepository;
import az.freight.repository.StaffUserRepository;
import az.freight.util.SecretBox;
import az.freight.util.Totp;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * İşçilər üçün iki mərhələli giriş (TOTP). Axın: quraşdır (QR) → tətbiqdəki kodla təsdiqlə → girişdə parol + kod.
 * Telefonu itirən işçi üçün admin 2FA-nı sıfırlaya bilər. Açar bazada şifrələnmiş saxlanır ({@link SecretBox}).
 */
@Service
public class StaffTwoFactorService {

    static final String ISSUER = "Freight Dispatch";

    private final StaffUserRepository users;
    private final StaffSessionRepository sessions;
    private final PasswordEncoder encoder;
    private final SecretBox box;
    private final Clock clock;

    @Autowired
    public StaffTwoFactorService(StaffUserRepository users, StaffSessionRepository sessions, PasswordEncoder encoder, SecretBox box) {
        this(users, sessions, encoder, box, Clock.systemUTC());
    }

    StaffTwoFactorService(StaffUserRepository users, StaffSessionRepository sessions, PasswordEncoder encoder, SecretBox box, Clock clock) {
        this.users = users;
        this.sessions = sessions;
        this.encoder = encoder;
        this.box = box;
        this.clock = clock;
    }

    public record Setup(String secret, String otpauthUrl) { }

    /** Girişdə: uyğun addım və ya −1. */
    long verify(StaffUser u, String code) {
        return Totp.verify(box.open(u.getTotpSecret()), code, clock.instant().getEpochSecond(), u.getTotpLastStep());
    }

    @Transactional
    public Setup setup(StaffUser me) {
        StaffUser u = load(me);
        if (u.isTotpEnabled()) throw new ApiException(HttpStatus.CONFLICT, "İki mərhələli giriş artıq açıqdır");
        String secret = Totp.newSecret();
        u.setTotpPendingSecret(box.seal(secret));
        users.save(u);
        return new Setup(secret, Totp.otpauthUrl(ISSUER, u.getEmail(), secret));
    }

    @Transactional
    public void enable(StaffUser me, String code) {
        StaffUser u = load(me);
        String pending = box.open(u.getTotpPendingSecret());
        if (pending == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Əvvəlcə QR kodu yaradın");
        long step = Totp.verify(pending, code, clock.instant().getEpochSecond(), null);
        if (step < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Kod yanlışdır. Telefonun saatının düz olduğunu yoxlayın");
        u.setTotpSecret(u.getTotpPendingSecret());
        u.setTotpPendingSecret(null);
        u.setTotpEnabled(true);
        u.setTotpLastStep(step);
        users.save(u);
    }

    /** Özü söndürür: parol + cari kod tələb olunur. */
    @Transactional
    public void disable(StaffUser me, String password, String code) {
        StaffUser u = load(me);
        if (!u.isTotpEnabled()) return;
        if (password == null || !encoder.matches(password, u.getPasswordHash())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Parol yanlışdır");
        }
        if (verify(u, code) < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Kod yanlışdır");
        clear(u);
    }

    /** Admin: telefonunu itirən işçi üçün. İşçinin bütün sessiyaları bağlanır. */
    @Transactional
    public void adminReset(Long staffId) {
        StaffUser u = users.findById(staffId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "İşçi tapılmadı"));
        clear(u);
        sessions.deleteByStaff(staffId);
    }

    private void clear(StaffUser u) {
        u.setTotpEnabled(false);
        u.setTotpSecret(null);
        u.setTotpPendingSecret(null);
        u.setTotpLastStep(null);
        users.save(u);
    }

    private StaffUser load(StaffUser me) {
        return users.findById(me.getId()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Hesab tapılmadı"));
    }
}
