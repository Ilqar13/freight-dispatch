package az.freight.service.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.client.RestClient;

/** OpenAI formatlı API (DeepSeek və s.): /chat/completions, tool_calls. */
class OpenAiClient extends HttpLlmClient {

    private final String apiKey;

    OpenAiClient(RestClient http, ObjectMapper json, String apiKey, String model, int maxTokens) {
        super(http, json, model, maxTokens);
        this.apiKey = apiKey;
    }

    @Override
    public Conversation start(String system, ArrayNode tools, List<ChatMessage> history) {
        ArrayNode messages = json.createArrayNode();
        messages.add(json.createObjectNode().put("role", "system").put("content", system));
        for (ChatMessage m : history) {
            if (m.image() == null) {
                messages.add(json.createObjectNode().put("role", m.role()).put("content", m.content()));
            } else {
                // Şəkilli mesaj: content bloklar massividir (DeepSeek Flash, GPT-4o)
                ArrayNode parts = json.createArrayNode();
                parts.addObject().put("type", "text").put("text", m.content());
                parts.addObject().put("type", "image_url").putObject("image_url").put("url", m.image());
                ObjectNode msg = json.createObjectNode().put("role", m.role());
                msg.set("content", parts);
                messages.add(msg);
            }
        }
        ArrayNode fnTools = json.createArrayNode();
        for (JsonNode t : tools) {
            ObjectNode fn = json.createObjectNode().put("name", t.path("name").asText())
                    .put("description", t.path("description").asText());
            fn.set("parameters", t.path("input_schema"));
            ObjectNode wrap = json.createObjectNode().put("type", "function");
            wrap.set("function", fn);
            fnTools.add(wrap);
        }
        return new Conversation() {
            @Override
            public LlmTurn next() {
                ObjectNode body = json.createObjectNode().put("model", model).put("max_tokens", maxTokens);
                body.set("messages", messages);
                if (fnTools.size() > 0) body.set("tools", fnTools);   // boş siyahını API qəbul etmir
                JsonNode msg = post("/chat/completions", body, h -> h.setBearerAuth(apiKey))
                        .path("choices").path(0).path("message");
                List<ToolCall> calls = new ArrayList<>();
                for (JsonNode call : msg.path("tool_calls")) {
                    calls.add(new ToolCall(call.path("id").asText(), call.path("function").path("name").asText(),
                            parseArgs(call.path("function").path("arguments").asText("{}"))));
                }
                return new LlmTurn(msg.path("content").asText("").trim(), calls, msg);
            }

            @Override
            public void addToolResults(LlmTurn turn, List<ToolOutput> outputs) {
                ObjectNode assistant = json.createObjectNode().put("role", "assistant")
                        .put("content", turn.raw().path("content").asText(""));
                assistant.set("tool_calls", turn.raw().path("tool_calls"));
                messages.add(assistant);
                for (ToolOutput o : outputs) {
                    messages.add(json.createObjectNode().put("role", "tool")
                            .put("tool_call_id", o.callId()).put("content", o.content()));
                }
            }
        };
    }

    private JsonNode parseArgs(String args) {
        try {
            JsonNode n = json.readTree(args.isBlank() ? "{}" : args);
            return n != null && n.isObject() ? n : null;
        } catch (Exception e) {
            return null;
        }
    }
}
