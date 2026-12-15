package az.freight.entity;

import java.time.Instant;

/** Parol/PİN ilə daxil olan hesab: uğursuz cəhd sayğacı və müvəqqəti blok (işçi, müştəri, sürücü). */
public interface LoginLockable {
    Long getId();

    int getFailedAttempts();

    void setFailedAttempts(int failedAttempts);

    Instant getLockedUntil();

    void setLockedUntil(Instant lockedUntil);
}
