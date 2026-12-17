package az.freight.repository;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface StaffUserRepository extends JpaRepository<StaffUser, Long> {
    Optional<StaffUser> findByEmail(String email);

    Page<StaffUser> findByRole(StaffRole role, Pageable pageable);

    long countByRoleAndActiveTrue(StaffRole role);

    // ---- Uğursuz giriş sayğacı: atomik, versiyanı artırmır (LoginCounter)

    @Transactional
    @Modifying
    @Query("update StaffUser s set s.failedAttempts = s.failedAttempts + 1 where s.id = :id")
    int incrementFailedAttempts(@Param("id") Long id);

    @Transactional
    @Modifying
    @Query("update StaffUser s set s.lockedUntil = :until, s.failedAttempts = 0 where s.id = :id and s.failedAttempts >= :max")
    int lockIfReached(@Param("id") Long id, @Param("max") int max, @Param("until") java.time.Instant until);

    @Transactional
    @Modifying
    @Query("update StaffUser s set s.failedAttempts = 0, s.lockedUntil = null where s.id = :id "
            + "and (s.failedAttempts <> 0 or s.lockedUntil is not null)")
    int resetFailedAttempts(@Param("id") Long id);
}
