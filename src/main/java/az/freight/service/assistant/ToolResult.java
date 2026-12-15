package az.freight.service.assistant;

import az.freight.dto.OrderDto;

/**
 * Alətin nəticəsi.
 *
 * @param text    modelə qayıdan mətn
 * @param changed yaradılan / ləğv edilən sifariş (yoxdursa null): interfeys siyahını yeniləyir
 * @param error   true — model bunu xəta kimi görür
 */
public record ToolResult(String text, OrderDto changed, boolean error) {

    public static ToolResult info(String text) {
        return new ToolResult(text, null, false);
    }

    public static ToolResult changed(String text, OrderDto order) {
        return new ToolResult(text, order, false);
    }

    public static ToolResult error(String text) {
        return new ToolResult(text, null, true);
    }
}
