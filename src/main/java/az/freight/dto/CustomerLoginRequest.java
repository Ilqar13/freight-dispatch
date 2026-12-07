package az.freight.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Email;
import lombok.Data;

@Data
public class CustomerLoginRequest {
    @NotBlank(message = "E-poçt tələb olunur")
    @Email(message = "E-poçt formatı yanlışdır")
    @Size(max = 200)
    private String email;

    @NotBlank(message = "Parol tələb olunur")
    private String password;
}
