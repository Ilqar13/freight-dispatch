package az.freight.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** Müştəri saytının (customer app) məzmunu. Redaktor dəyişir, hamı oxuyur. */
@Data
public class SiteContentDto {
    @NotBlank(message = "Şirkət adı tələb olunur") @Size(max = 100)
    private String companyName;

    @NotBlank(message = "Başlıq tələb olunur") @Size(max = 150)
    private String heroTitle;

    @Size(max = 400)
    private String heroSubtitle;

    @Size(max = 3000)
    private String about;

    @Valid
    @Size(max = 12, message = "Ən çox 12 xidmət")
    private List<ServiceItem> services = new ArrayList<>();

    @Size(max = 30) private String phone;
    @Email(message = "E-poçt formatı yanlışdır") @Size(max = 200) private String email;
    @Size(max = 300) private String address;
    @Size(max = 100) private String workingHours;

    /** Yalnız cavabda. */
    private Instant updatedAt;
    private String updatedBy;

    @Data
    public static class ServiceItem {
        @NotBlank(message = "Xidmətin adı tələb olunur") @Size(max = 100)
        private String title;
        @Size(max = 500)
        private String description;
    }
}
