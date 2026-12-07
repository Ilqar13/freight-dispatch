package az.freight.dto;

import az.freight.enums.StaffRole;
import java.time.Instant;
import lombok.Data;

@Data
public class StaffDto {
    private Long id;
    private String fullName;
    private String email;
    private StaffRole role;
    private boolean active;
    private Instant createdAt;
}
