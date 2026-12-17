package az.freight.service.assistant;

import az.freight.dto.OrderDto;
import az.freight.dto.SupportOfferDto;

/**
 * Alətin nəticəsi.
 *
 * @param text    modelə qayıdan mətn
 * @param changed yaradılan / ləğv edilən sifariş (yoxdursa null): interfeys siyahını yeniləyir
 * @param error   true — model bunu xəta kimi görür
 * @param support canlı dəstək təklifi (live_support): interfeys "Canlı dəstəyə qoşul" düyməsini göstərir
 */
public record ToolResult(String text, OrderDto changed, boolean error, SupportOfferDto support) {

    public ToolResult(String text, OrderDto changed, boolean error) {
        this(text, changed, error, null);
    }

    public static ToolResult info(String text) {
        return new ToolResult(text, null, false);
    }

    public static ToolResult changed(String text, OrderDto order) {
        return new ToolResult(text, order, false);
    }

    public static ToolResult error(String text) {
        return new ToolResult(text, null, true);
    }

    public static ToolResult support(String text, SupportOfferDto offer) {
        return new ToolResult(text, null, false, offer);
    }
}
