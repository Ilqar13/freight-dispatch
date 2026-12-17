package az.freight.media;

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

/** Yüklənmiş faylın metadatası (V115). Məzmun diskdədir: {@link MediaStore}. */
@Entity
@Table(name = "media_file")
@Getter @Setter @NoArgsConstructor
public class MediaFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false) private String kind;
    @Column(name = "content_type", nullable = false) private String contentType;
    @Column(name = "size_bytes", nullable = false) private long sizeBytes;
    @Column(name = "storage_key", nullable = false, unique = true) private String storageKey;
    private String owner;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
}
