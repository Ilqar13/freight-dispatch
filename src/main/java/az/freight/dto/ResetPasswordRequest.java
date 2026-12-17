package az.freight.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @NotBlank(message = "Link etibarsızdır") @Size(max = 200) String token,
        @NotBlank(message = "Parol tələb olunur")
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).{8,64}$", message = "Parol ən azı 8 simvol olmalı, hərf və rəqəm ehtiva etməlidir")
        String password) { }
