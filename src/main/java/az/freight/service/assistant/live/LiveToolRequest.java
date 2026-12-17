package az.freight.service.assistant.live;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Gemini-nin göndərdiyi alət çağırışı ({@code toolCall.functionCalls[i]}): klient onu olduğu kimi ötürür. */
public record LiveToolRequest(@NotBlank @Size(max = 64) String name, JsonNode args) {
}
