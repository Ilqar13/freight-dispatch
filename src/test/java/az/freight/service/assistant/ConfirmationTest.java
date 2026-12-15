package az.freight.service.assistant;

import static az.freight.service.assistant.PendingAction.Kind.CANCEL_ORDER;
import static az.freight.service.assistant.PendingAction.Kind.CREATE_ORDER;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class ConfirmationTest {

    @ParameterizedTest
    @ValueSource(strings = {"Bəli", "hə", "Hə, təsdiq edirəm", "Bəli, təsdiq edirəm, göndərin.", "TƏSDİQ EDİRƏM", "ok",
            "Bəli, zəhmət olmasa", "Да, подтверждаю", "yes, confirm", "Razıyam!", "olsun",
            "Bəli, hər şey düzgündür, təsdiq edirəm, göndərin.", "Yes, confirmed, please send.", "Да, всё верно, подтверждаю.",
            "Да, подтверждаю, отправляйте."})
    void plainAgreementConfirms(String msg) {
        assertThat(Confirmation.isPlainYes(msg, CREATE_ORDER)).as(msg).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hə, amma 5 ton yox, 8 ton", "bəli, saat 10-da olsun", "yox", "xeyr, hələ göndərmə",
            "Hmm, fikirləşim", "zəhmət olmasa", "çox sağ olun", "", "   ", "Bəli. Bir də Gəncəyə 5 ton un lazımdır",
            "ləğv edin", "bəli ləğv et", "Bəli, xüsusi daşımaya razıyam, dispetçer əl ilə həll etsin.", "Bəli, ayrı-ayrı maşın olsun."})
    void changesRefusalsAndExtraContentDoNotConfirm(String msg) {
        assertThat(Confirmation.isPlainYes(msg, CREATE_ORDER)).as(msg).isFalse();
    }

    @Test
    void cancelWordsConfirmOnlyCancellation() {
        assertThat(Confirmation.isPlainYes("Bəli, ləğv edin.", CANCEL_ORDER)).isTrue();
        assertThat(Confirmation.isPlainYes("Bəli, ləğv edin.", CREATE_ORDER)).isFalse();
        assertThat(Confirmation.isPlainYes("yox, ləğv etmə", CANCEL_ORDER)).isFalse();
        assertThat(Confirmation.isPlainYes(null, CANCEL_ORDER)).isFalse();
    }
}
