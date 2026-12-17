package az.freight.support;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Canlı dəstək operatoru olan işçi (V117). */
@Entity
@Table(name = "support_operator")
@Getter @Setter @NoArgsConstructor
public class SupportOperator {

    @Id
    @Column(name = "staff_id") private Long staffId;
    @Column(nullable = false) private boolean available;
    @Column(name = "last_seen_at") private Instant lastSeenAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
}
