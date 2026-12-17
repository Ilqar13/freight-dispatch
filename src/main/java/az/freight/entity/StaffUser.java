package az.freight.entity;

import az.freight.enums.StaffRole;
import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import org.hibernate.annotations.DynamicUpdate;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Dispetçer tətbiqinin istifadəçisi: e-poçt + parol ilə daxil olur. */
@Entity
@DynamicUpdate
@Table(name = "staff_user")
@Getter @Setter @NoArgsConstructor
public class StaffUser implements LoginLockable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    /** Həmişə kiçik hərflə. */
    @Column(nullable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StaffRole role;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "totp_enabled", nullable = false)
    private boolean totpEnabled;

    @Column(name = "totp_secret")
    private String totpSecret;

    @Column(name = "totp_pending_secret")
    private String totpPendingSecret;

    @org.hibernate.annotations.OptimisticLock(excluded = true)  // hər 2FA girişində dəyişir
    @Column(name = "totp_last_step")
    private Long totpLastStep;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    /**
     * Eyni anda redaktə: ikinci yazan 409 alır (optimistic locking). Giriş sayğacları bazada ayrıca sorğu ilə
     * yenilənir və versiyanı artırmır — sürücünün girişi admin formasını "köhnə" etmir.
     */
    @Version
    private long version;
}
