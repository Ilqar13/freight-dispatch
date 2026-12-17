package az.freight.payment;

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

/** Bir ödəniş cəhdi (V114). */
@Entity
@Table(name = "payment")
@Getter @Setter @NoArgsConstructor
public class Payment {

    public static final String PENDING = "PENDING";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "order_id", nullable = false) private Long orderId;
    @Column(name = "customer_id") private Long customerId;
    @Column(nullable = false) private double amount;
    @Column(nullable = false) private String currency = "AZN";
    @Column(nullable = false) private String method;
    @Column(nullable = false) private String provider;
    @Column(nullable = false) private String status = PENDING;
    @Column(nullable = false, unique = true) private String reference;
    @Column(name = "provider_ref") private String providerRef;
    @Column(name = "checkout_url") private String checkoutUrl;
    private String message;
    private String actor;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "completed_at") private Instant completedAt;
    /** Pulun alındığı gün (köçürmədə bankın tarixi ola bilər). */
    @Column(name = "paid_on") private java.time.LocalDate paidOn;
    /** Ləğv (storno): səhv qeyd olunmuş ödəniş silinmir, ləğv olunur və cəmə daxil edilmir. */
    @Column(name = "voided_at") private Instant voidedAt;
    @Column(name = "void_reason") private String voidReason;
    @Column(name = "voided_by") private String voidedBy;

    /** Borcu azaldan ödənişdir: uğurlu və ləğv olunmayıb. */
    public boolean counts() {
        return SUCCESS.equals(status) && voidedAt == null;
    }
}
