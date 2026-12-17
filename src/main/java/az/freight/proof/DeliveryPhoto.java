package az.freight.proof;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Yükləmə və ya boşaltma şəkli (V115). */
@Entity
@Table(name = "delivery_photo")
@Getter @Setter @NoArgsConstructor
public class DeliveryPhoto {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "order_id", nullable = false) private Long orderId;
    @Column(name = "driver_id", nullable = false) private Long driverId;
    @Column(nullable = false) private String stage;
    @Column(name = "media_id", nullable = false) private Long mediaId;
    private Double lat;
    private Double lon;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
}
