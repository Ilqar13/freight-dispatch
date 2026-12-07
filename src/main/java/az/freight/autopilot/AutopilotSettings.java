package az.freight.autopilot;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalTime;

/**
 * Avtopilot ayarları (autopilot_settings, tək sətir).
 *
 * @param maxPickupKm    maşın yükləmə nöqtəsindən ən çox bu qədər uzaqda olsun (düz xətt, km)
 * @param confirmMinutes sürücü bu qədər dəqiqədə "Qəbul et" basmasa, növbəti maşına keçilir
 * @param maxAttempts    neçə sürücü cavab vermədikdən/imtina etdikdən sonra sifariş dispetçerə qaytarılır
 * @param maxTons        bundan ağır yüklər həmişə dispetçerə
 * @param skipHazardous  təhlükəli (ADR) yüklər həmişə dispetçerə
 * @param urgentAuto     təcili sifarişləri də avtomatik təyin et (false = təcililər dispetçerə)
 * @param workFrom       iş saatları (Asia/Baku); bu saatlardan kənarda avtopilot gözləyir
 * @param leadHours      yükləmə vaxtına bu qədər saat qalmış təyin et (yükləmə vaxtı yoxdursa dərhal)
 * @param activeSince    bu vaxtdan əvvəl yaranmış sifarişlərə toxunma (null = hamısı); yandıranda təyin olunur
 */
public record AutopilotSettings(
        @NotNull AutopilotMode mode,
        @DecimalMin("1") double maxPickupKm,
        @Min(1) @Max(240) int confirmMinutes,
        @Min(1) @Max(20) int maxAttempts,
        @DecimalMin("0.1") double maxTons,
        boolean skipHazardous,
        boolean urgentAuto,
        @NotNull LocalTime workFrom,
        @NotNull LocalTime workTo,
        @Min(0) @Max(168) int leadHours,
        Instant activeSince,
        String updatedBy,
        Instant updatedAt
) {
    /** İş saatlarının içindədirmi. workFrom > workTo olarsa gecəni keçən aralıq kimi baxılır (22:00–06:00). */
    public boolean withinHours(LocalTime now) {
        if (workFrom.equals(workTo)) return true;   // 00:00–00:00 = bütün gün
        return workFrom.isBefore(workTo)
                ? !now.isBefore(workFrom) && now.isBefore(workTo)
                : !now.isBefore(workFrom) || now.isBefore(workTo);
    }
}
