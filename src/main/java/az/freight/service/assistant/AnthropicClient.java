package az.freight.service.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.client.RestClient;

/** Anthropic Messages API: /v1/messages, tool_use / tool_result blokları. */
class AnthropicClient extends HttpLlmClient {

    private final String apiKey;

    AnthropicClient(RestClient http, ObjectMapper json, String apiKey, String model, int maxTokens) {
        super(http, json, model, maxTokens);
        this.apiKey = apiKey;
    }

    @Override
    public Conversation start(String system, ArrayNode tools, List<ChatMessage> history) {
        ArrayNode messages = json.createArrayNode();
        for (ChatMessage m : history) {
            if (m.image() == null) {
                messages.add(json.createObjectNode().put("role", m.role()).put("content", m.content()));
            } else {
                // data:image/jpeg;base64,XXXX → Claude-un image bloku
                int comma = m.image().indexOf(',');
                String mediaType = m.image().substring(5, m.image().indexOf(';'));
                ArrayNode parts = json.createArrayNode();
                ObjectNode src = parts.addObject().put("type", "image").putObject("source");
                src.put("type", "base64").put("media_type", mediaType).put("data", m.image().substring(comma + 1));
                parts.addObject().put("type", "text").put("text", m.content());
                ObjectNode msg = json.createObjectNode().put("role", m.role());
                msg.set("content", parts);
                messages.add(msg);
            }
        }
        return new Conversation() {
            @Override
            public LlmTurn next() {
                ObjectNode body = json.createObjectNode().put("model", model).put("max_tokens", maxTokens).put("system", system);
                if (tools.size() > 0) body.set("tools", tools);   // boş siyahını API qəbul etmir
                body.set("messages", messages);
                JsonNode res = post("/v1/messages", body, h -> {
                    h.set("x-api-key", apiKey);
                    h.set("anthropic-version", "2023-06-01");
                });
                JsonNode content = res.path("content");
                StringBuilder text = new StringBuilder();
                List<ToolCall> calls = new ArrayList<>();
                for (JsonNode b : content) {
                    String type = b.path("type").asText();
                    if ("text".equals(type)) text.append(b.path("text").asText());
                    else if ("tool_use".equals(type)) {
                        JsonNode in = b.path("input");
                        calls.add(new ToolCall(b.path("id").asText(), b.path("name").asText(), in.isObject() ? in : null));
                    }
                }
                // stop_reason "tool_use" olmadan gələn tool_use bloklarına (max_tokens kəsilməsi) əməl etmirik
                if (!"tool_use".equals(res.path("stop_reason").asText())) calls = List.of();
                return new LlmTurn(text.toString().trim(), calls, content);
            }

            @Override
            public void addToolResults(LlmTurn turn, List<ToolOutput> outputs) {
                ObjectNode assistant = json.createObjectNode().put("role", "assistant");
                assistant.set("content", turn.raw());
                messages.add(assistant);
                ArrayNode results = json.createArrayNode();
                for (ToolOutput o : outputs) {
                    ObjectNode r = json.createObjectNode().put("type", "tool_result").put("tool_use_id", o.callId())
                            .put("content", o.content());
                    if (o.error()) r.put("is_error", true);
                    results.add(r);
                }
                ObjectNode user = json.createObjectNode().put("role", "user");
                user.set("content", results);
                messages.add(user);
            }
        };
    }
}
