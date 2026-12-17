package az.freight.service.assistant.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Mövcud alət sxemlərini ({@code ToolSchemas}, JSON Schema) Gemini {@code functionDeclarations} formatına çevirir:
 * {@code input_schema} → {@code parameters}, tiplər böyük hərflə (OBJECT, STRING...). Yalnız sxemlərimizdə olan
 * açarlar köçürülür (type, description, enum, properties, required, items).
 */
final class GeminiToolSchemas {

    /** Canlı danışıqda olmayan alətlər: sifarişi yalnız müştəri ekrandakı düymə ilə təsdiqləyir. */
    static final Set<String> EXCLUDED = Set.of("confirm_action");

    private static final Map<String, String> TYPES = Map.of(
            "object", "OBJECT", "string", "STRING", "number", "NUMBER",
            "integer", "INTEGER", "boolean", "BOOLEAN", "array", "ARRAY");

    private GeminiToolSchemas() {
    }

    static ArrayNode functionDeclarations(ObjectMapper json, ArrayNode tools) {
        ArrayNode out = json.createArrayNode();
        for (JsonNode t : tools) {
            String name = t.path("name").asText();
            if (EXCLUDED.contains(name)) continue;
            ObjectNode f = out.addObject().put("name", name).put("description", t.path("description").asText());
            JsonNode schema = t.path("input_schema");
            // Parametrsiz alət: Gemini boş OBJECT-i qəbul edir, amma "parameters"-i ümumiyyətlə verməmək daha təmizdir
            if (schema.path("properties").size() > 0) f.set("parameters", schema(json, schema));
        }
        return out;
    }

    static ObjectNode schema(ObjectMapper json, JsonNode in) {
        ObjectNode s = json.createObjectNode();
        String type = in.path("type").asText("string").toLowerCase(Locale.ROOT);
        s.put("type", TYPES.getOrDefault(type, "STRING"));
        if (in.hasNonNull("description")) s.put("description", in.get("description").asText());
        if (in.has("enum")) s.set("enum", in.get("enum").deepCopy());
        if (in.has("properties")) {
            ObjectNode props = s.putObject("properties");
            in.get("properties").fields().forEachRemaining(e -> props.set(e.getKey(), schema(json, e.getValue())));
        }
        if (in.has("required")) s.set("required", in.get("required").deepCopy());
        if (in.has("items")) s.set("items", schema(json, in.get("items")));
        return s;
    }
}
