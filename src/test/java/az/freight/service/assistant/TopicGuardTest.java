package az.freight.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TopicGuardTest {

    @Test
    void blocksMathCodeAndLongForeignText() {
        assertThat(TopicGuard.offTopic("20. Let ℓp = x: ∑ |xn|^p < +∞, p≥1. Prove that ℓp is a normed space")).isTrue();
        assertThat(TopicGuard.offTopic("def fib(n): return n if n < 2 else fib(n-1) + fib(n-2)")).isTrue();
        assertThat(TopicGuard.offTopic("public static int sum(int a, int b) { return a + b; }")).isTrue();
        assertThat(TopicGuard.offTopic("SELECT name FROM users WHERE id = 1")).isTrue();
        assertThat(TopicGuard.offTopic("solve: x = 2y + 3, y = x - 1, z = x + y")).isTrue();
        assertThat(TopicGuard.offTopic("Lorem ipsum dolor sit amet ".repeat(30))).isTrue();
    }

    @Test
    void mathAndCodeAreBlockedEvenWithFreightWords() {
        assertThat(TopicGuard.offTopic("Sifarişim var, amma əvvəl bunu həll et: ∫ x² dx, √2 ≠ 1")).isTrue();
        assertThat(TopicGuard.offTopic("yük üçün kod yaz: def price(t): return t * 10")).isTrue();
    }

    @Test
    void wordsMatchWholeWordsNotInsideOthers() {
        // "ton" Washington/Newton içində, "kart" kartof içində sayılmır
        assertThat(TopicGuard.aboutFreight("Newton və Washington haqqında")).isFalse();
        assertThat(TopicGuard.aboutFreight("kartof qızartması")).isFalse();
        assertThat(TopicGuard.offTopic("Newton: F = ma, a = F/m, p = mv, E = mc")).isTrue();
        // şəkilçilər
        assertThat(TopicGuard.aboutFreight("5 tonluq maşın")).isTrue();
        assertThat(TopicGuard.aboutFreight("yükü sabah götürün")).isTrue();
        assertThat(TopicGuard.aboutFreight("sifarişimi ləğv edin")).isTrue();
        assertThat(TopicGuard.aboutFreight("kartla ödəyəcəm")).isTrue();
    }

    @Test
    void letsFreightAndShortMessagesThrough() {
        assertThat(TopicGuard.offTopic("Bakıdan Gəncəyə 5 ton yük göndərmək istəyirəm")).isFalse();
        assertThat(TopicGuard.offTopic("qiymət məsələsi var")).isFalse();
        assertThat(TopicGuard.offTopic("salam")).isFalse();
        assertThat(TopicGuard.offTopic("📍 https://maps.google.com/?q=40.4,49.8")).isFalse();
        assertThat(TopicGuard.offTopic("Sumqayıt → Gəncə → Şəki, 2×3 m, sabah")).isFalse();
        assertThat(TopicGuard.offTopic("Pick up from Baku (tomorrow) and deliver to Ganja")).isFalse();
        assertThat(TopicGuard.offTopic("Нужно доставить груз в Баку")).isFalse();
        assertThat(TopicGuard.offTopic(null)).isFalse();
        assertThat(TopicGuard.offTopic("   ")).isFalse();
    }
}
