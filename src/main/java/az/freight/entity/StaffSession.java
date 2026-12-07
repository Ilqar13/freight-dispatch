package az.freight.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** İşçi sessiyası. Tokenin özü saxlanmır, yalnız SHA-256 hash-i. */
@Entity
@Table(name = "staff_session")
@Getter @Setter @NoArgsConstructor
public class StaffSession {
    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "staff_id", nullable = false)
    private Long staffId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
