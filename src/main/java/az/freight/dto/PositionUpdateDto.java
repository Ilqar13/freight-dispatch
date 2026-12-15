package az.freight.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class PositionUpdateDto {
    // Double + @NotNull: sahə göndərilməyibsə 0,0 (okean) qəbul olunmasın, 400 qayıtsın
    @NotNull @DecimalMin("-90") @DecimalMax("90")
    private Double lat;

    @NotNull @DecimalMin("-180") @DecimalMax("180")
    private Double lon;
}
