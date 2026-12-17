package az.freight.rating;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Müştərinin çatdırılmış sifarişə verdiyi qiymət (V115). */
@Entity
@Table(name = "order_rating")
@Getter @Setter @NoArgsConstructor
public class OrderRating {

    @Id
    @Column(name = "order_id") private Long orderId;
    @Column(name = "customer_id", nullable = false) private Long customerId;
    @Column(name = "driver_id") private Long driverId;
    /** Bazada smallint (V115): Hibernate validasiyası int gözləməsin. */
    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(nullable = false) private int stars;
    private String comment;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false) private Instant updatedAt = Instant.now();
}
