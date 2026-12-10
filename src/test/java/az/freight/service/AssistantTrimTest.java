package az.freight.service;

import az.freight.dto.AssistantRequest;
import az.freight.exception.ApiException;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AssistantTrimTest {

    private static AssistantRequest.Msg msg(String role, String content) {
        AssistantRequest.Msg m = new AssistantRequest.Msg();
        m.setRole(role);
        m.setContent(content);
        return m;
    }

    @Test
    void leadingAssistantMessagesAreDropped() {
        var list = List.of(msg("assistant", "köhnə cavab"), msg("user", "370 ton"), msg("assistant", "aydındır"), msg("user", "hə"));
        assertThat(AssistantService.fromFirstUser(list)).extracting(AssistantRequest.Msg::getContent)
                .containsExactly("370 ton", "aydındır", "hə");
    }

    @Test
    void noUserMessageIsRejected() {
        assertThatThrownBy(() -> AssistantService.fromFirstUser(List.of(msg("assistant", "salam"))))
                .isInstanceOf(ApiException.class);
    }
}
