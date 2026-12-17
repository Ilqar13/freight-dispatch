package az.freight.service;

import az.freight.dto.StaffDto;
import az.freight.dto.StaffUpsertDto;
import az.freight.entity.StaffUser;
import az.freight.enums.StaffRole;
import az.freight.exception.ApiException;
import az.freight.exception.ResourceNotFoundException;
import az.freight.repository.StaffSessionRepository;
import az.freight.repository.StaffUserRepository;
import az.freight.util.EmailUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * İşçilərin idarəsi. Qaydalar:
 *  - SUPER_ADMIN hamını idarə edir; ADMIN yalnız DISPATCHER və EDITOR-u.
 *  - Heç kim özünü silə, passiv edə və ya rolunu dəyişə bilməz.
 *  - Sonuncu aktiv SUPER_ADMIN silinə / passiv edilə / endirilə bilməz.
 */
@Service
@RequiredArgsConstructor
public class StaffService {

    private final StaffUserRepository users;
    private final StaffSessionRepository sessions;
    private final PasswordEncoder encoder;

    @Transactional(readOnly = true)
    public Page<StaffDto> list(StaffRole role, Pageable pageable) {
        Page<StaffUser> page = role == null ? users.findAll(pageable) : users.findByRole(role, pageable);
        return page.map(StaffAuthService::toDto);
    }

    @Transactional
    public StaffDto create(StaffUser actor, StaffUpsertDto dto) {
        requireCanManage(actor, dto.getRole());
        if (dto.getPassword() == null || dto.getPassword().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "password: Parol tələb olunur");
        }
        String email = EmailUtil.normalize(dto.getEmail());
        ensureEmailFree(email, null);
        StaffUser u = new StaffUser();
        u.setFullName(dto.getFullName().trim());
        u.setEmail(email);
        u.setRole(dto.getRole());
        u.setActive(dto.isActive());
        u.setPasswordHash(encoder.encode(dto.getPassword()));
        return StaffAuthService.toDto(users.save(u));
    }

    @Transactional
    public StaffDto update(StaffUser actor, Long id, StaffUpsertDto dto) {
        StaffUser u = find(id);
        Versions.check(dto.getVersion(), u.getVersion());
        requireCanManage(actor, u.getRole());
        requireCanManage(actor, dto.getRole());
        boolean self = u.getId().equals(actor.getId());
        if (self && (dto.getRole() != u.getRole() || !dto.isActive())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Öz rolunuzu dəyişə və ya hesabınızı passiv edə bilməzsiniz");
        }
        if (u.getRole() == StaffRole.SUPER_ADMIN && u.isActive()
                && (dto.getRole() != StaffRole.SUPER_ADMIN || !dto.isActive())) {
            requireAnotherSuperAdmin();
        }
        String email = EmailUtil.normalize(dto.getEmail());
        ensureEmailFree(email, id);
        u.setFullName(dto.getFullName().trim());
        u.setEmail(email);
        u.setRole(dto.getRole());
        u.setActive(dto.isActive());
        if (dto.getPassword() != null && !dto.getPassword().isBlank()) {
            u.setPasswordHash(encoder.encode(dto.getPassword()));
            u.setFailedAttempts(0);
            u.setLockedUntil(null);
            sessions.deleteByStaff(id);
        }
        if (!dto.isActive()) {
            sessions.deleteByStaff(id);
        }
        return StaffAuthService.toDto(users.saveAndFlush(u));
    }

    @Transactional
    public void delete(StaffUser actor, Long id) {
        StaffUser u = find(id);
        if (u.getId().equals(actor.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Öz hesabınızı silə bilməzsiniz");
        }
        requireCanManage(actor, u.getRole());
        if (u.getRole() == StaffRole.SUPER_ADMIN && u.isActive()) {
            requireAnotherSuperAdmin();
        }
        users.delete(u);
    }

    private void requireCanManage(StaffUser actor, StaffRole target) {
        if (!actor.getRole().canManage(target)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Bu rolda istifadəçini idarə etməyə icazəniz yoxdur");
        }
    }

    private void requireAnotherSuperAdmin() {
        if (users.countByRoleAndActiveTrue(StaffRole.SUPER_ADMIN) <= 1) {
            throw new ApiException(HttpStatus.CONFLICT, "Sonuncu aktiv super admin silinə və ya dəyişdirilə bilməz");
        }
    }

    private void ensureEmailFree(String email, Long selfId) {
        users.findByEmail(email).ifPresent(o -> {
            if (!o.getId().equals(selfId)) {
                throw new ApiException(HttpStatus.CONFLICT, "Bu e-poçt ilə istifadəçi artıq var");
            }
        });
    }

    private StaffUser find(Long id) {
        return users.findById(id).orElseThrow(() -> ResourceNotFoundException.of("İstifadəçi", id));
    }
}
