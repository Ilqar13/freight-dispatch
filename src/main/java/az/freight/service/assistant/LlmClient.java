package az.freight.service.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.List;

/**
 * Dil modeli provayderi (Anthropic və ya OpenAI formatlı API, məs. DeepSeek). Alət dövrü provayderdən asılı deyil:
 * {@link Conversation#next()} modelin növbəti cavabını, {@link Conversation#addToolResults} alət nəticələrini göndərir.
 */
public interface LlmClient {

    Conversation start(String system, ArrayNode tools, List<ChatMessage> history);

    interface Conversation {
        /** Modeli çağırır. Vaxt bitsə və ya API xəta versə {@link az.freight.exception.ApiException} atır. */
        LlmTurn next();

        void addToolResults(LlmTurn turn, List<ToolOutput> outputs);
    }

    /** @param image müştərinin bu mesajla göndərdiyi şəkil (data URL, yalnız cari mesajda); yoxdursa null */
    record ChatMessage(String role, String content, String image) {
        public ChatMessage(String role, String content) {
            this(role, content, null);
        }
    }

    /** @param input JSON obyekti; model səhv JSON göndəribsə null */
    record ToolCall(String id, String name, JsonNode input) { }

    /** @param raw provayderin xam cavabı (tarixçəyə olduğu kimi qaytarmaq üçün) */
    record LlmTurn(String text, List<ToolCall> toolCalls, JsonNode raw) {
        public boolean wantsTools() {
            return toolCalls != null && !toolCalls.isEmpty();
        }
    }

    record ToolOutput(String callId, String content, boolean error) { }
}
