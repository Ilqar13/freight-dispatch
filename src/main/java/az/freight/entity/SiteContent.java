package az.freight.entity;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Müştəri saytının məzmunu: tək sətir (id = 1), JSON mətn. */
@Entity
@Table(name = "site_content")
@Getter @Setter @NoArgsConstructor
public class SiteContent {
    public static final short ID = 1;

    @Id
    private Short id = ID;

    @Column(nullable = false, columnDefinition = "text")
    private String data;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by")
    private String updatedBy;
}
