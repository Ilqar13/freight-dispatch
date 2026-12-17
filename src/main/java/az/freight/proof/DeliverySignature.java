package az.freight.proof;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Alıcının imzası və ya imzalamamasının səbəbi (V115). Sifariş başına sonuncu saxlanılır. */
@Entity
@Table(name = "delivery_signature")
@Getter @Setter @NoArgsConstructor
public class DeliverySignature {

    @Id
    @Column(name = "order_id") private Long orderId;
    @Column(name = "driver_id", nullable = false) private Long driverId;
    @Column(name = "receiver_name", nullable = false) private String receiverName;
    @Column(name = "media_id") private Long mediaId;
    @Column(name = "refusal_reason") private String refusalReason;
    private String remark;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
}
