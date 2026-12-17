package az.freight.support;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupportOperatorRepository extends JpaRepository<SupportOperator, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SupportOperator o where o.staffId = :id")
    Optional<SupportOperator> findForUpdate(@Param("id") Long staffId);
}
