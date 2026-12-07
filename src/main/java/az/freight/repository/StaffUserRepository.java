package az.freight.repository;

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
}
