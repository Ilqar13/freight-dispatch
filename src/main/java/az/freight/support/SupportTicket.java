package az.freight.support;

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

/** Canlı dəstək müraciəti (V117). Status: WAITING (növbədə) → ACTIVE (operator aparır) → CLOSED. */
@Entity
@Table(name = "support_ticket")
@Getter @Setter @NoArgsConstructor
public class SupportTicket {

    public static final String WAITING = "WAITING";
    public static final String ACTIVE = "ACTIVE";
    public static final String CLOSED = "CLOSED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "customer_id", nullable = false) private Long customerId;
    @Column(name = "order_id") private Long orderId;
    @Column(nullable = false) private String topic;
    private String stage;
    private String summary;
    @Column(nullable = false) private String status = WAITING;
    @Column(name = "assigned_staff_id") private Long assignedStaffId;
    @Column(name = "assigned_at") private Instant assignedAt;
    @Column(name = "auto_close", nullable = false) private boolean autoClose = true;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "closed_at") private Instant closedAt;
    @Column(name = "closed_by") private String closedBy;
    @Column(name = "closer_name") private String closerName;
    private String resolution;
    @Column(name = "customer_seen_id", nullable = false) private long customerSeenId;
    @Column(name = "staff_seen_id", nullable = false) private long staffSeenId;
    @Column(name = "customer_active_at") private Instant customerActiveAt;
    @Column(name = "price_check") private String priceCheck;
    @Column(name = "price_before") private Double priceBefore;
    @Column(name = "price_after") private Double priceAfter;
    @Column(name = "price_note") private String priceNote;

    public boolean open() {
        return !CLOSED.equals(status);
    }
}
