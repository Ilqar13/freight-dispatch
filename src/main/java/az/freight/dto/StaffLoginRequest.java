package az.freight.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class StaffLoginRequest {
    @NotBlank(message = "E-poçt tələb olunur")
    @Email(message = "E-poçt formatı yanlışdır")
    @Size(max = 200)
    private String email;

    @NotBlank(message = "Parol tələb olunur")
    @Size(max = 100)
    private String password;

    /** İki mərhələli giriş açıqdırsa: autentifikator tətbiqindəki 6 rəqəmli kod. */
    @Size(max = 10)
    private String code;
}
