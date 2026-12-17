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

/** Söhbətdəki mesaj: mətn, şəkil, video və ya səs (V117). */
@Entity
@Table(name = "support_message")
@Getter @Setter @NoArgsConstructor
public class SupportMessage {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String STAFF = "STAFF";
    public static final String SYSTEM = "SYSTEM";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "ticket_id", nullable = false) private Long ticketId;
    @Column(nullable = false) private String sender;
    @Column(name = "sender_name") private String senderName;
    @Column(name = "staff_id") private Long staffId;
    private String body;
    @Column(name = "media_id") private Long mediaId;
    @Column(name = "media_kind") private String mediaKind;
    @Column(name = "voice_seconds") private Double voiceSeconds;
    @Column(name = "voice_peaks") private String voicePeaks;
    private String transcript;
    @Column(name = "transcript_status") private String transcriptStatus;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
}
