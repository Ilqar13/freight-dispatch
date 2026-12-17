package az.freight.dto;

import az.freight.enums.StaffRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** İstifadəçi yaratmaq / dəyişmək. Yaradanda parol məcburidir, dəyişəndə boş = köhnəsi qalır. */
@Data
public class StaffUpsertDto {
    @NotBlank(message = "Ad, soyad tələb olunur")
    @Size(max = 200)
    private String fullName;

    @NotBlank(message = "E-poçt tələb olunur")
    @Email(message = "E-poçt formatı yanlışdır")
    @Size(max = 200)
    private String email;

    @NotNull(message = "Rol tələb olunur")
    private StaffRole role;

    private boolean active = true;

    @Pattern(regexp = "^$|^(?=.*[A-Za-z])(?=.*\\d).{8,64}$",
            message = "Parol ən azı 8 simvol olmalı, hərf və rəqəm ehtiva etməlidir")
    private String password;

    /** Optimistic locking: redaktədə geri göndərin; başqası dəyişibsə 409. */
    private Long version;
}
