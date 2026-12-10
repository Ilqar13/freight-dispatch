package az.freight.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VoiceServiceCleanTest {

    @Test
    void markdownAndEmojiAreNotSpoken() {
        String s = VoiceService.clean("Salam! Dəqiqləşdirim:\n\n- Yükləmə: **Abşeron**\n- Çəki: 15 ton?\n🤖 Qiymət: 260 ₼\n\nTəsdiqləyin.");
        assertThat(s).isEqualTo("Salam! Dəqiqləşdirim: Yükləmə: Abşeron. Çəki: 15 ton? Qiymət: 260 manat. Təsdiqləyin.");
    }

    @Test
    void longTextIsCutAtSentence() {
        String s = VoiceService.clean("Bir cümlə. ".repeat(400));
        assertThat(s.length()).isLessThanOrEqualTo(VoiceService.MAX_CHARS);
        assertThat(s).endsWith(".");
    }

    @Test
    void ssmlIsEscaped() {
        assertThat(VoiceService.escape("a < b & 'c'")).isEqualTo("a &lt; b &amp; &apos;c&apos;");
    }

    @Test
    void speakingRateIsValidatedAndClamped() {
        assertThat(VoiceService.rate("+20%")).isEqualTo("+20%");
        assertThat(VoiceService.rate("15%")).isEqualTo("+15%");
        assertThat(VoiceService.rate("-10%")).isEqualTo("-10%");
        assertThat(VoiceService.rate("+300%")).isEqualTo("+100%");
        assertThat(VoiceService.rate("1.3")).isEqualTo("1.3");
        assertThat(VoiceService.rate("5")).isEqualTo("2.0");
        assertThat(VoiceService.rate("fast")).isEqualTo("fast");
        assertThat(VoiceService.rate("'><x")).isEqualTo("0%");   // SSML-ə heç nə sızmasın
        assertThat(VoiceService.rate(null)).isEqualTo("0%");
    }
}
