package az.freight.repository;

import az.freight.entity.StaffSession;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface StaffSessionRepository extends JpaRepository<StaffSession, String> {

    @Modifying
    @Query("delete from StaffSession s where s.expiresAt < :now")
    int deleteExpired(@Param("now") Instant now);

    @Modifying
    @Query("delete from StaffSession s where s.staffId = :staffId")
    int deleteByStaff(@Param("staffId") Long staffId);
}
