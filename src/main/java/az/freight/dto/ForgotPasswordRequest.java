package az.freight.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ForgotPasswordRequest(
        @NotBlank(message = "E-poçt tələb olunur") @Email(message = "E-poçt formatı yanlışdır") @Size(max = 200) String email) { }
