package az.freight.autopilot;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/** Avtopilot API-sinin sorğu və cavabları. */
public final class AutopilotDtos {

    private AutopilotDtos() {}

    /**
     * PUT /api/autopilot. includePending: avtopilot indi yandırılırsa, artıq gözləyən sifarişləri də təyin etsin
     * (false = yalnız bundan sonra gələnlər).
     */
    public record UpdateRequest(@NotNull @Valid AutopilotSettings settings, boolean includePending) {}

    /** GET /api/autopilot */
    public record Overview(AutopilotSettings settings, Stats stats, boolean canEdit, String zone) {}

    /**
     * Son 24 saat.
     * @param counts           qərar növü → say (ASSIGNED, SUGGESTED, SKIPPED, TIMEOUT, DECLINED, HANDED_BACK, WARNED, OVERDUE)
     * @param topReasons       ən çox "niyə təyin olunmadı" səbəbləri
     * @param suggestionsTaken təklif olduğu kimi qəbul edilən (SUGGEST rejimi)
     * @param suggestionsTotal təklif verilib sonra təyin olunan sifarişlər
     * @param confirmed        sürücü vaxtında təsdiqlədi
     * @param timedOut         sürücü cavab vermədi
     * @param declined         sürücü imtina etdi
     * @param avgConfirmSeconds təsdiqə qədər orta vaxt
     * @param pending          hazırda gözləyən sifariş (avtopilotun baxdığı)
     */
    public record Stats(Map<String, Long> counts, List<AutopilotStore.ReasonCount> topReasons,
                        long suggestionsTaken, long suggestionsTotal,
                        long confirmed, long timedOut, long declined, double avgConfirmSeconds, int pending) {}

    /** PUT /api/order/{id}/manual */
    public record ManualRequest(boolean manualOnly) {}
}
