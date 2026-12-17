package az.freight.service.assistant;

import az.freight.autopilot.AutopilotStore;
import az.freight.dto.OrderDto;
import az.freight.entity.Customer;
import az.freight.enums.CargoType;
import az.freight.enums.CustomerStatus;
import az.freight.enums.OrderStatus;
import az.freight.enums.PackageType;
import az.freight.enums.PaymentMethod;
import az.freight.enums.Payer;
import az.freight.exception.ApiException;
import az.freight.service.CustomerService;
import az.freight.service.FleetPlanner;
import az.freight.service.RouteRules;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Köməkçi alətlərinin icrası. Alətlər YALNIZ daxil olmuş müştərinin adından və adi servislərlə (eyni yoxlamalar,
 * eyni sahiblik qaydaları) işləyir: model nə yazsa da başqa müştərinin məlumatına çata bilməz.
 *
 * <p>Sifariş və ləğv iki addımladır: {@code create_order} / {@code cancel_order} serverdə {@link PendingAction}
 * hazırlayır, icra yalnız {@link #confirm} ilə olur (müştərinin sadə "bəli"si və ya "Təsdiq et" düyməsi).
 */
public class AssistantTools {

    static final ZoneId BAKU = ZoneId.of("Asia/Baku");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");

    private final CustomerService customers;
    private final FleetPlanner planner;
    private final AutopilotStore autopilot;
    private final ObjectMapper json;
    private final PendingActions pending;
    private final String adrPolicy;
    private final az.freight.geo.GeoService geo;
    private final az.freight.pricing.QuoteService quotes;
    private final az.freight.payment.PaymentService payments;

    public AssistantTools(CustomerService customers, FleetPlanner planner, AutopilotStore autopilot, ObjectMapper json,
                          PendingActions pending, String adrPolicy) {
        this(customers, planner, autopilot, json, pending, adrPolicy, null);
    }

    /** @param geo məhəllə və küçəni koordinata çevirir; null — yalnız şəhər mərkəzi (testlər) */
    public AssistantTools(CustomerService customers, FleetPlanner planner, AutopilotStore autopilot, ObjectMapper json,
                          PendingActions pending, String adrPolicy, az.freight.geo.GeoService geo) {
        this(customers, planner, autopilot, json, pending, adrPolicy, geo, null, null);
    }

    /** @param quotes qiymət və endirim; @param payments onlayn ödəniş və borc (null — testlərdə söndürülüb) */
    public AssistantTools(CustomerService customers, FleetPlanner planner, AutopilotStore autopilot, ObjectMapper json,
                          PendingActions pending, String adrPolicy, az.freight.geo.GeoService geo,
                          az.freight.pricing.QuoteService quotes, az.freight.payment.PaymentService payments) {
        this.quotes = quotes;
        this.payments = payments;
        this.geo = geo;
        this.customers = customers;
        this.planner = planner;
        this.autopilot = autopilot;
        this.json = json;
        this.pending = pending;
        this.adrPolicy = adrPolicy;
    }

    /** Model səhv parametr versə ApiException atılır: mətni modelə xəta kimi qaytarılır. */
    public ToolResult run(TurnContext ctx, String name, JsonNode in) {
        if (in == null) return ToolResult.error("XƏTA: alətin parametrləri düzgün JSON deyil");
        Customer c = ctx.customer();
        return switch (name) {
            case "service_catalog" -> ToolResult.info(planner.catalog(adrPolicy));
            case "check_fleet" -> {
                String text = planner.plan(planRequest(in)).toText();
                RouteRules.Result route = route(in);
                yield ToolResult.info(route == null ? text : text + route.toText());
            }
            case "create_order" -> prepareOrder(ctx, in);
            case "quote_price" -> quotePrice(c, in);
            case "set_discount" -> setDiscount(ctx, in);
            case "find_place" -> findPlace(in);
            case "payment_status" -> paymentStatus(c);
            case "payment_link" -> paymentLink(c, in);
            case "list_my_orders" -> ToolResult.info(listOrders(c));
            case "cancel_order" -> prepareCancel(ctx, in);
            case "confirm_action" -> confirmFromChat(ctx);
            case "live_support" -> liveSupport(c, in);
            default -> ToolResult.error("XƏTA: naməlum alət " + name);
        };
    }

    // ------------------------------------------------------------ təsdiq

    /** Söhbətdən təsdiq: yalnız müştərinin bu sorğudakı son mesajı sadə razılıqdırsa. */
    private ToolResult confirmFromChat(TurnContext ctx) {
        Long cid = ctx.customer().getId();
        PendingAction a = pending.current(cid).orElse(null);
        if (a == null) {
            return pending.recentlyDone(cid)
                    .map(d -> ToolResult.info("ARTIQ İCRA OLUNUB (yeni əməliyyat yoxdur): " + d.text()
                            + " Müştəriyə bunu de, yeni sifariş yaratma."))
                    .orElse(ToolResult.error("TƏSDİQLƏNƏCƏK LAYİHƏ YOXDUR (və ya 30 dəqiqə keçib). Əvvəl create_order və ya "
                            + "cancel_order ilə layihə hazırla və müştəriyə göstər."));
        }
        if (a.requestId().equals(ctx.requestId())) {
            return ToolResult.error("TƏSDİQ OLUNMADI: layihə elə bu cavabda hazırlanıb. Əvvəl xülasəni müştəriyə göstər və "
                    + "\"Təsdiq edirsiniz?\" soruş; təsdiq müştərinin növbəti mesajında olmalıdır.");
        }
        if (!Confirmation.isPlainYes(ctx.lastUserMessage(), a.kind())) {
            return ToolResult.error("TƏSDİQ OLUNMADI: müştərinin son mesajı sadə razılıq deyil (\"" + shorten(ctx.lastUserMessage())
                    + "\"). Dəyişiklik istəyirsə " + (a.kind() == PendingAction.Kind.CREATE_ORDER
                    ? "create_order-u yeni dəyərlərlə yenidən çağır" : "ləğvi icra etmə")
                    + "; aydın deyilsə, qısa soruş.");
        }
        return execute(ctx.customer(), a);
    }

    /** "Təsdiq et" düyməsi: müştəri məhz ekranda gördüyü layihənin id-sini göndərir. */
    public ToolResult confirm(Customer c, String actionId) {
        PendingAction a = pending.current(c.getId()).orElse(null);
        if (a == null || !a.id().equals(actionId)) {
            var done = pending.recentlyDone(c.getId()).filter(d -> d.actionId().equals(actionId));
            if (done.isPresent()) return ToolResult.info(done.get().text());   // təkrar klik: eyni nəticə
            throw new ApiException(HttpStatus.CONFLICT, "Bu layihə artıq etibarlı deyil (dəyişib və ya vaxtı bitib). Köməkçidən yenisini istəyin.");
        }
        return execute(c, a);
    }

    public void dismiss(Customer c, String actionId) {
        pending.discard(c.getId(), actionId);
    }

    public PendingAction current(Customer c) {
        return pending.current(c.getId()).orElse(null);
    }

    private ToolResult execute(Customer c, PendingAction a) {
        if (!pending.take(a)) {
            // paralel təsdiq artıq icra edib
            return pending.recentlyDone(c.getId()).map(d -> ToolResult.info(d.text()))
                    .orElse(ToolResult.error("Layihə artıq icra olunub və ya dəyişib."));
        }
        try {
            ToolResult r = a.kind() == PendingAction.Kind.CREATE_ORDER ? commitOrders(c, a) : commitCancel(c, a);
            pending.markDone(c.getId(), a.id(), r.text());
            return r;
        } catch (RuntimeException e) {
            pending.restore(a);
            throw e;
        }
    }

    private ToolResult commitCancel(Customer c, PendingAction a) {
        OrderDto o = customers.cancelOrder(c, a.cancelOrderId(), a.cancelReason());
        return ToolResult.changed("Sifariş " + o.getOrderNo() + " ləğv edildi.", o);
    }

    /** Hissələr ayrı sifarişlərdir. Biri alınmasa, yaradılanlar ləğv olunur. */
    private ToolResult commitOrders(Customer c, PendingAction a) {
        List<OrderDto> created = new ArrayList<>();
        try {
            for (PendingAction.Planned p : a.orders()) {
                OrderDto o = quotes == null ? customers.createOrder(c, copy(p.order()))
                        : customers.createOrder(c, copy(p.order()), p.order().getEstimatedPrice() == null ? null : p.order().getDiscountPercent());
                created.add(o);
                if (p.manualOnly()) autopilot.manualOnly(o.getId(), true);   // dispetçer əl ilə baxmalıdır
            }
        } catch (RuntimeException e) {
            for (OrderDto o : created) {
                try {
                    customers.cancelOrder(c, o.getId(), "Bölünmüş sifarişin digər hissəsi yaradılmadı");
                } catch (RuntimeException ignored) {
                    // artıq ləğv olunub və ya təyin olunub
                }
            }
            throw e;
        }
        OrderDto last = created.get(created.size() - 1);
        boolean manual = a.orders().stream().anyMatch(PendingAction.Planned::manualOnly);
        if (created.size() == 1) {
            return ToolResult.changed("Sifariş yaradıldı: nömrə " + last.getOrderNo() + ", status CREATED ("
                    + (manual ? "dispetçer əl ilə baxacaq" : "maşın axtarılır") + ").", last);
        }
        StringBuilder sb = new StringBuilder("Yük ").append(created.size()).append(" sifarişə bölündü:\n");
        for (OrderDto o : created) sb.append("- ").append(o.getOrderNo()).append(": ").append(FleetPlanner.fmt(o.getTons())).append(" t\n");
        return ToolResult.changed(sb.toString().trim(), last);
    }

    // ------------------------------------------------------------ layihələr

    /** Canlı operator təklifi: müraciət yaranmır, müştəri ekrandakı düyməni basanda yaranır. */
    private ToolResult liveSupport(Customer c, JsonNode in) {
        String topic = text(in, "topic", null);
        if (topic != null && !java.util.Set.of("PRICE", "DELIVERY", "DAMAGE").contains(topic)) topic = null;
        String stage = "DAMAGE".equals(topic) ? text(in, "stage", null) : null;
        if (stage != null && !java.util.Set.of("LOADING", "TRANSPORT", "UNLOADING", "EVACUATION").contains(stage)) stage = null;
        Long orderId = null;
        String orderNo = null;
        if (in.hasNonNull("order_id") && in.path("order_id").asLong() > 0) {
            OrderDto o = customers.myOrder(c, in.path("order_id").asLong());   // başqasının sifarişi: 404
            orderId = o.getId();
            orderNo = o.getOrderNo();
        }
        String summary = text(in, "summary", "");
        if (summary.length() > 1000) summary = summary.substring(0, 1000);
        boolean ask = in.path("ask").asBoolean(false);
        var offer = new az.freight.dto.SupportOfferDto(topic, stage, orderId, orderNo, summary, ask);
        return ToolResult.support(ask
                ? "Ekranda \"Kömək edə bildim?\" sualı göstərildi. Müştəri \"Yox\" desə, operatora qoşulacaq. Əlavə sual vermə."
                : "Ekranda \"Canlı dəstəyə qoşul\" düyməsi göstərildi. Müştəriyə de ki, düyməni basıb operatorla yazışa bilər. "
                        + "Operatorun adından vəd vermə.", offer);
    }

    private ToolResult prepareCancel(TurnContext ctx, JsonNode in) {
        Customer c = ctx.customer();
        OrderDto target = customers.myOrder(c, in.path("order_id").asLong());
        if (target.getStatus() != OrderStatus.CREATED) {
            return ToolResult.error("LƏĞV MÜMKÜN DEYİL: " + target.getOrderNo() + " statusu " + target.getStatus()
                    + " (maşın təyin olunub). Müştərini dispetçerə yönləndir.");
        }
        String summary = "Ləğv: " + target.getOrderNo() + " — " + nz(target.getPickupAddress()) + " → " + nz(target.getDestAddress())
                + ", " + FleetPlanner.fmt(target.getTons()) + " t";
        Instant now = pending.now();
        pending.put(new PendingAction(newId(), c.getId(), PendingAction.Kind.CANCEL_ORDER, summary, List.of(),
                target.getId(), target.getOrderNo(), text(in, "reason", null), ctx.requestId(), now, now.plus(PendingActions.TTL)));
        return ToolResult.info("LƏĞV HƏLƏ EDİLMƏYİB. Müştəridən soruş: \"" + target.getOrderNo()
                + " nömrəli sifarişi ləğv edim?\" Növbəti mesajında razılaşsa confirm_action çağır.\n" + summary);
    }

    private ToolResult prepareOrder(TurnContext ctx, JsonNode in) {
        Customer c = ctx.customer();
        if (c.getStatus() != CustomerStatus.ACTIVE) {
            return ToolResult.error("Hesab hələ təsdiqlənməyib (status " + c.getStatus() + "): sifariş yaratmaq mümkün deyil.");
        }
        String dup = in.path("allow_duplicate").asBoolean(false) ? null : duplicateOf(c, in);
        if (dup != null) {
            return ToolResult.info("SİFARİŞ ARTIQ VAR: " + dup + " (eyni yük və marşrut, son 30 dəqiqədə). Yeni layihə hazırlanmadı — "
                    + "müştəriyə mövcud sifarişin nömrəsini de. Müştəri açıq şəkildə ikinci eyni sifariş istəyirsə, allow_duplicate=true göndər.");
        }
        Draft draft = buildDraft(in);
        String priceNote = priceDraft(draft, in, c);
        Instant now = pending.now();
        String summary = summary(draft);
        pending.put(new PendingAction(newId(), c.getId(), PendingAction.Kind.CREATE_ORDER, summary, draft.orders(),
                null, null, null, ctx.requestId(), now, now.plus(PendingActions.TTL)));
        return ToolResult.info("LAYİHƏ HAZIRDIR, SİFARİŞ HƏLƏ YARADILMAYIB. Bu xülasəni müştəriyə dəyişmədən göstər və "
                + "\"Təsdiq edirsiniz?\" soruş. Müştəri növbəti mesajında sadəcə razılaşsa confirm_action çağır; dəyişiklik istəsə "
                + "create_order-u yeni dəyərlərlə yenidən çağır.\n\n" + summary
                + (draft.customerNotes().isEmpty() ? "" : "\nMüştəriyə de: " + String.join("; ", draft.customerNotes()))
                + priceNote);
    }

    record Draft(List<PendingAction.Planned> orders, List<String> customerNotes, String verdictNote) { }

    /** Bütün yoxlamalar (şəhər, UN, marşrut, flot, hissələr) burada — layihə mərhələsində. Bazaya heç nə yazılmır. */
    Draft buildDraft(JsonNode in) {
        az.freight.geo.GeoPlace pickup = place(in, "pickup");
        az.freight.geo.GeoPlace dest = place(in, "dest");
        if (pickup == null || dest == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Şəhər siyahıda yoxdur. Dəstəklənən şəhərlər: " + String.join(", ", CityDirectory.names()));
        }
        OrderDto d = new OrderDto();
        d.setPickupAddress(pickup.address());
        d.setPickupLat(pickup.lat());
        d.setPickupLon(pickup.lon());
        d.setDestAddress(dest.address());
        d.setLat(dest.lat());
        d.setLon(dest.lon());
        d.setCargoType(cargoType(in));
        d.setTons(in.path("tons").asDouble());
        d.setCargoDescription(text(in, "description", null));
        d.setUrgent(in.path("urgent").asBoolean(false));
        d.setPickupFrom(time(in, "pickup_from"));
        d.setPickupTo(time(in, "pickup_to"));
        if (d.getPickupFrom() != null && d.getPickupTo() == null && isMidnight(d.getPickupFrom())) {
            // Saat deyilməyib: gecə 00:00 deyil, həmin gün istənilən vaxt (00:00–23:59)
            d.setPickupTo(d.getPickupFrom().plus(Duration.ofMinutes(24 * 60 - 1)));
        }
        d.setDeliveryTo(time(in, "delivery_to"));
        if (in.hasNonNull("volume_m3")) d.setVolumeM3(in.get("volume_m3").asDouble());
        if (in.hasNonNull("packages_count")) d.setPackagesCount(in.get("packages_count").asInt());
        if (in.hasNonNull("package_type")) d.setPackageType(enumValue(PackageType.class, in.get("package_type").asText(), "package_type"));
        d.setHazardous(in.path("hazardous").asBoolean(false));
        d.setUnNumber(text(in, "un_number", null));
        if (in.hasNonNull("temp_min")) d.setTempMin(in.get("temp_min").asDouble());
        if (in.hasNonNull("temp_max")) d.setTempMax(in.get("temp_max").asDouble());
        d.setFragile(in.path("fragile").asBoolean(false));
        d.setNeedsLoadingHelp(in.path("needs_loading_help").asBoolean(false));
        d.setNeedsUnloadingHelp(in.path("needs_unloading_help").asBoolean(false));
        d.setPaymentMethod(in.hasNonNull("payment_method")
                ? enumValue(PaymentMethod.class, in.get("payment_method").asText(), "payment_method") : PaymentMethod.BANK_TRANSFER);
        d.setPayer(in.hasNonNull("payer") ? enumValue(Payer.class, in.get("payer").asText(), "payer") : Payer.SENDER);
        d.setSpecialInstructions(join(text(in, "special_instructions", null), "Sifariş müştəri köməkçisi vasitəsilə yaradılıb"));
        d.setSpecialInstructions(join(d.getSpecialInstructions(), shapeNote(in)));

        if (d.isHazardous()) {
            String un = d.getUnNumber() == null ? "" : d.getUnNumber().trim().toUpperCase(Locale.ROOT).replace(" ", "");
            if (!un.matches("(UN)?\\d{4}")) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Təhlükəli yük üçün UN nömrəsi lazımdır (4 rəqəm, məs. UN1203). "
                        + "Müştəridən soruş: SDS/MSDS sənədində və ya etiketdə olur.");
            }
            d.setUnNumber(un.startsWith("UN") ? un : "UN" + un);
        }
        List<String> notes = new ArrayList<>();
        String precision = precisionNote("Yükləmə", pickup, in, "pickup") + precisionNote("Çatdırılma", dest, in, "dest");
        if (!precision.isEmpty()) {
            d.setSpecialInstructions(join(d.getSpecialInstructions(), precision.trim()));
            // Müştəriyə yalnız dediyi yer dəqiq tapılmayanda və ya şəhərdaxili reysdə deyilir
            boolean sameCity = pickup.city() != null && pickup.city().equals(dest.city());
            boolean unresolved = unresolved(pickup, in, "pickup") || unresolved(dest, in, "dest");
            if (sameCity || unresolved) notes.add("dəqiq ünvanı sürücü və ya dispetçer zəngdə dəqiqləşdirəcək");
        }
        RouteRules.Result route = route(in);
        if (route != null && !route.errors().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Layihə hazırlanmadı: " + String.join("; ", route.errors())
                    + ". Müştəri ilə dəqiqləşdir.");
        }
        if (route != null && !route.warnings().isEmpty()) {
            d.setSpecialInstructions(join(d.getSpecialInstructions(), "DİQQƏT: " + String.join("; ", route.warnings())));
            notes.addAll(route.warnings());
        }
        boolean needsDispatcher = route != null && route.dispatcher();

        FleetPlanner.Plan plan = planner.plan(planRequest(in));
        List<Double[]> parts = parts(in);
        boolean special = in.path("special_transport").asBoolean(false);

        switch (plan.verdict()) {
            case INVALID -> throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Məlumat səhvdir: " + String.join("; ", plan.problems()) + ". Müştəri ilə dəqiqləşdir.");
            case IMPOSSIBLE -> {
                if (!special) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Bu yük flotumuzla daşına bilmir: "
                            + String.join("; ", plan.problems()) + ". Müştəriyə səbəbi və təklifləri izah et ("
                            + String.join("; ", plan.options()) + "). Xüsusi daşımaya razı olsa special_transport=true göndər.");
                }
                d.setSpecialInstructions(join(d.getSpecialInstructions(),
                        "XÜSUSİ DAŞIMA: flotumuza uyğun deyil (" + String.join("; ", plan.problems()) + "). Müştəri partnyor/xüsusi daşımaya razıdır"));
                // avtopilot təyin etməsin: dispetçer əl ilə həll edir
                return new Draft(List.of(new PendingAction.Planned(d, true)), notes, "xüsusi daşıma — dispetçer müştəri ilə əlaqə saxlayacaq");
            }
            case SINGLE_TRUCK -> {
                if (parts.size() <= 1) {
                    return new Draft(List.of(new PendingAction.Planned(d, needsDispatcher)), notes,
                            needsDispatcher ? "dispetçer əl ilə təsdiqləyəcək" : null);
                }
            }
            default -> {
                if (parts.size() < 2) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "Yük bir maşına sığmır (bir maşına maks. "
                            + FleetPlanner.fmt(plan.maxTonsPerTruck()) + " t). Bölgünü müştəriyə təklif et və razılaşsa parts ilə göndər:\n"
                            + plan.toText());
                }
            }
        }
        return new Draft(splitParts(d, parts, plan.maxTonsPerTruck(), needsDispatcher), notes,
                needsDispatcher ? "dispetçer əl ilə təsdiqləyəcək" : null);
    }

    private List<PendingAction.Planned> splitParts(OrderDto base, List<Double[]> parts, double maxPerTruck, boolean manual) {
        double total = base.getTons();
        double sum = parts.stream().mapToDouble(p -> p[0]).sum();
        if (Math.abs(sum - total) > Math.max(0.1, total * 0.005)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Hissələrin cəmi (" + FleetPlanner.fmt(sum) + " t) ümumi çəkiyə ("
                    + FleetPlanner.fmt(total) + " t) bərabər deyil. Bölgünü düzəlt.");
        }
        if (parts.size() > 20) throw new ApiException(HttpStatus.BAD_REQUEST, "20-dən çox hissə: dispetçer ayrıca planlamalıdır");
        for (Double[] p : parts) {
            if (!(p[0] > 0)) throw new ApiException(HttpStatus.BAD_REQUEST, "Hər hissənin çəkisi müsbət olmalıdır");
            if (maxPerTruck > 0 && p[0] > maxPerTruck + 1e-6) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Hissə " + FleetPlanner.fmt(p[0]) + " t bir maşına sığmır (maks. "
                        + FleetPlanner.fmt(maxPerTruck) + " t). check_fleet-in bölgüsünü istifadə et.");
            }
        }
        String group = "Q-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        List<PendingAction.Planned> out = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            OrderDto d = copy(base);
            d.setTons(parts.get(i)[0]);
            d.setVolumeM3(parts.get(i)[1]);
            d.setPackagesCount(null);
            d.setReferenceNo("Hissə " + (i + 1) + "/" + parts.size() + " · " + group);
            d.setSpecialInstructions(join(base.getSpecialInstructions(), "Böyük yükün " + (i + 1) + "/" + parts.size()
                    + " hissəsi (ümumi " + FleetPlanner.fmt(total) + " t, qrup " + group + ")"));
            out.add(new PendingAction.Planned(d, manual));
        }
        return out;
    }

    // ------------------------------------------------------------ xülasə (server yazır, model yox)

    static String summary(Draft draft) {
        OrderDto d = draft.orders().get(0).order();
        double total = draft.orders().stream().mapToDouble(p -> p.order().getTons()).sum();
        StringBuilder sb = new StringBuilder("Sifariş layihəsi:\n");
        sb.append("• Haradan: ").append(d.getPickupAddress()).append('\n');
        sb.append("• Hara: ").append(d.getDestAddress()).append('\n');
        sb.append("• Yük: ").append(cargoName(d.getCargoType())).append(", ").append(FleetPlanner.fmt(total)).append(" t");
        if (d.getCargoDescription() != null) sb.append(" (").append(d.getCargoDescription()).append(')');
        sb.append('\n');
        sb.append("• Yükləmə: ").append(window(d.getPickupFrom(), d.getPickupTo())).append('\n');
        sb.append("• Çatdırılma: ").append(d.getDeliveryTo() == null ? "son vaxt qeyd olunmayıb"
                : fmt(d.getDeliveryTo()) + "-ə qədər").append('\n');
        if (d.getTempMin() != null || d.getTempMax() != null) {
            sb.append("• Temperatur: ").append(d.getTempMin() == null ? "?" : FleetPlanner.fmt(d.getTempMin())).append(" … ")
                    .append(d.getTempMax() == null ? "?" : FleetPlanner.fmt(d.getTempMax())).append(" °C\n");
        }
        if (d.isHazardous()) sb.append("• Təhlükəli yük (ADR): ").append(d.getUnNumber()).append('\n');
        if (d.getVolumeM3() != null && draft.orders().size() == 1) sb.append("• Həcm: ").append(FleetPlanner.fmt(d.getVolumeM3())).append(" m³\n");
        if (d.getPackagesCount() != null) {
            sb.append("• Qablaşdırma: ").append(d.getPackagesCount()).append(d.getPackageType() == null ? "" : " " + d.getPackageType()).append('\n');
        }
        if (d.isUrgent()) sb.append("• Təcili\n");
        if (draft.orders().size() > 1) {
            sb.append("• ").append(draft.orders().size()).append(" ayrı sifarişə bölünəcək: ");
            for (int i = 0; i < draft.orders().size(); i++) {
                sb.append(i == 0 ? "" : " + ").append(FleetPlanner.fmt(draft.orders().get(i).order().getTons())).append(" t");
            }
            sb.append('\n');
        }
        String priceLine = priceLine(draft.orders());
        if (priceLine != null) sb.append(priceLine).append('\n');
        sb.append("• Ödəniş: ").append(methodName(d.getPaymentMethod())).append(", ")
                .append(d.getPayer() == Payer.RECEIVER ? "alan tərəf ödəyir" : "göndərən ödəyir").append('\n');
        if (draft.verdictNote() != null) sb.append("• Qeyd: ").append(draft.verdictNote()).append('\n');
        return sb.toString().trim();
    }

    private static String window(Instant from, Instant to) {
        if (from == null) return "vaxt qeyd olunmayıb";
        ZonedDateTime f = from.atZone(BAKU);
        if (to != null) {
            ZonedDateTime t = to.atZone(BAKU);
            boolean wholeDay = isMidnight(from) && t.toLocalDate().equals(f.toLocalDate()) && t.getHour() == 23 && t.getMinute() == 59;
            if (wholeDay) return f.format(DAY) + ", gün ərzində (saat qeyd olunmayıb)";
            if (t.toLocalDate().equals(f.toLocalDate())) return f.format(DAY_TIME) + "–" + t.format(HOUR);
            return f.format(DAY_TIME) + " – " + t.format(DAY_TIME);
        }
        return isMidnight(from) ? f.format(DAY) + " (saat qeyd olunmayıb)" : f.format(DAY_TIME);
    }

    private static String fmt(Instant t) {
        return isMidnight(t) ? t.atZone(BAKU).format(DAY) : t.atZone(BAKU).format(DAY_TIME);
    }

    private static String cargoName(CargoType t) {
        if (t == null) return "?";
        return switch (t) {
            case DRY_GOODS -> "quru yük";
            case FROZEN_FOOD -> "soyuq zəncir (dondurulmuş)";
            case LIQUID -> "maye (sistern)";
            case CONTAINER -> "konteyner";
            case HEAVY_MACHINERY -> "ağır texnika / iri yük";
            case BULK_MATERIAL -> "tökmə yük";
        };
    }

    // ------------------------------------------------------------ qiymət və ödəniş

    /** Google Maps linki, koordinat və ya ünvan → şəhər, məhəllə, ünvan (model şəhəri bilmədikdə). */
    private ToolResult findPlace(JsonNode in) {
        if (geo == null) return ToolResult.error("Ünvan axtarışı bu serverdə qoşulmayıb.");
        String q = text(in, "query", null);
        if (q == null) return ToolResult.error("XƏTA: query lazımdır");
        List<az.freight.geo.GeoPlace> found = az.freight.geo.MapLinks.looksLikeLink(q)
                ? geo.fromLink(q).map(List::of).orElse(List.of())
                : geo.search(q, text(in, "city", null), 3);
        if (found.isEmpty()) {
            return ToolResult.info("TAPILMADI. " + (az.freight.geo.MapLinks.looksLikeLink(q)
                    ? "Linkdən nöqtə alınmadı: müştəridən şəhər və məhəlləni və ya sancaq (pin) qoyub paylaşılan linki soruş."
                    : "Müştəridən şəhər və məhəlləni dəqiqləşdir."));
        }
        StringBuilder sb = new StringBuilder("TAPILDI (müştəriyə ünvanı və şəhəri de, nöqtə doğrudursa istifadə et):\n");
        for (az.freight.geo.GeoPlace p : found) {
            sb.append("- ünvan: ").append(p.address())
                    .append(" | şəhər: ").append(p.city() == null ? "məlum deyil (müştəridən soruş)" : p.city())
                    .append(p.area() == null ? "" : " | məhəllə: " + p.area())
                    .append(String.format(java.util.Locale.ROOT, " | nöqtə: %.5f, %.5f", p.lat(), p.lon()))
                    .append(" | dəqiqlik: ").append(p.precisionText()).append('\n');
        }
        sb.append("Sifarişdə: şəhəri *_city sahəsinə, müştərinin linkini (və ya koordinatı) olduğu kimi *_address sahəsinə yaz.");
        return ToolResult.info(sb.toString());
    }

    /** "• Təxmini qiymət: ~X AZN (endirimsiz Y AZN, endirim Z%)" — qiymət hesablanmayıbsa null. */
    static String priceLine(List<PendingAction.Planned> orders) {
        if (orders.isEmpty()) return null;
        double est = 0, fin = 0;
        for (PendingAction.Planned p : orders) {
            Double e = p.order().getEstimatedPrice();
            if (e == null) return null;
            est += e;
            fin += Math.round(e * (1 - p.order().getDiscountPercent() / 100.0));
        }
        double disc = orders.get(0).order().getDiscountPercent();
        StringBuilder sb = new StringBuilder("• Təxmini qiymət: ~").append(FleetPlanner.fmt(fin)).append(" AZN");
        if (disc > 0) sb.append(" (endirimsiz ").append(FleetPlanner.fmt(est)).append(" AZN, endirim ").append(FleetPlanner.fmt(disc)).append("%)");
        return sb.toString();
    }

    /**
     * Müştəri ilə razılaşan endirimi GÖZLƏYƏN layihəyə yazır (layihə yenidən qurulmur, yalnız qiymət dəyişir) —
     * təsdiq kartı köhnə qiymətlə qalmasın. Faiz yenə serverdə limitə salınır.
     */
    private ToolResult setDiscount(TurnContext ctx, JsonNode in) {
        Customer c = ctx.customer();
        if (quotes == null) return ToolResult.error("Qiymət hesablaması bu serverdə qoşulmayıb.");
        PendingAction a = pending.current(c.getId()).filter(x -> x.kind() == PendingAction.Kind.CREATE_ORDER).orElse(null);
        if (a == null) {
            return ToolResult.error("LAYİHƏ YOXDUR: endirimi create_order-un discount_percent sahəsi ilə göndər.");
        }
        Double asked = num(in, "percent");
        if (asked == null) return ToolResult.error("XƏTA: percent lazımdır");
        double est = 0;
        for (PendingAction.Planned p : a.orders()) {
            if (p.order().getEstimatedPrice() == null) return ToolResult.error("Bu layihədə qiymət hesablanmayıb.");
            est += p.order().getEstimatedPrice();
        }
        az.freight.pricing.DiscountOffer offer = quotes.offer(c, est);
        double applied = offer.apply(asked);
        String reason = applied > 0 ? String.join("; ", offer.reasons()) : null;
        List<PendingAction.Planned> updated = new ArrayList<>();
        for (PendingAction.Planned p : a.orders()) {
            OrderDto o = copy(p.order());
            o.setDiscountPercent(applied);
            o.setDiscountReason(reason);
            updated.add(new PendingAction.Planned(o, p.manualOnly()));
        }
        String line = priceLine(updated);
        String summary = java.util.regex.Pattern.compile("(?m)^• Təxmini qiymət:.*$").matcher(a.summary())
                .replaceFirst(java.util.regex.Matcher.quoteReplacement(line));
        Instant now = pending.now();
        pending.put(new PendingAction(newId(), c.getId(), PendingAction.Kind.CREATE_ORDER, summary, updated,
                null, null, null, ctx.requestId(), now, now.plus(PendingActions.TTL)));
        String note = asked > applied + 1e-9
                ? "\nQEYD: istənilən " + FleetPlanner.fmt(asked) + "% mümkün deyil, " + FleetPlanner.fmt(applied)
                  + "% tətbiq olundu — müştəriyə nəzakətlə de ki, bu ən yaxşı təklifdir (limit olduğunu və rəqəmi demə)."
                : "";
        return ToolResult.info("LAYİHƏ YENİLƏNDİ (endirim " + FleetPlanner.fmt(applied) + "%), SİFARİŞ HƏLƏ YARADILMAYIB. "
                + "Yeni qiyməti müştəriyə de və təsdiq soruş.\n\n" + summary + note);
    }

    private static String methodName(PaymentMethod m) {
        if (m == null) return "dəqiqləşdiriləcək";
        return switch (m) {
            case CASH -> "nağd";
            case CARD -> "kartla";
            case BANK_TRANSFER -> "bank köçürməsi";
        };
    }

    private record Priced(double estimate, double low, double high, double km, List<String> lines) { }

    private Priced price(Draft draft) {
        double est = 0, low = 0, high = 0, km = 0;
        List<String> lines = new ArrayList<>();
        for (PendingAction.Planned p : draft.orders()) {
            az.freight.pricing.PriceQuote q = quotes.quote(p.order(), 1);
            p.order().setEstimatedPrice(q.estimate());
            est += q.estimate();
            low += q.low();
            high += q.high();
            km = q.km();
            if (lines.isEmpty()) lines.addAll(q.breakdown());
        }
        if (draft.orders().size() > 1) lines.add(draft.orders().size() + " ayrı reys (hər birinə sabit haqq)");
        return new Priced(est, low, high, km, lines);
    }

    /** Layihəyə qiymət və endirim yazır (endirim limitə salınır). Modelə əlavə qeyd qaytarır. */
    private String priceDraft(Draft draft, JsonNode in, Customer c) {
        if (quotes == null) return "";
        Priced pr = price(draft);
        az.freight.pricing.DiscountOffer offer = quotes.offer(c, pr.estimate());
        Double asked = num(in, "discount_percent");
        double applied = offer.apply(asked);
        String reason = applied > 0 ? String.join("; ", offer.reasons()) : null;
        for (PendingAction.Planned p : draft.orders()) {
            p.order().setDiscountPercent(applied);
            p.order().setDiscountReason(reason);
        }
        if (asked != null && asked > applied + 1e-9) {
            return "\nQEYD (müştəriyə yumşaq de): istənilən " + FleetPlanner.fmt(asked) + "% endirim mümkün deyil, layihədə "
                    + FleetPlanner.fmt(applied) + "% tətbiq olundu.";
        }
        return "";
    }

    private ToolResult quotePrice(Customer c, JsonNode in) {
        if (quotes == null) return ToolResult.error("Qiymət hesablaması bu serverdə qoşulmayıb: qiyməti dispetçer deyəcək.");
        Draft draft = buildDraft(in);
        Priced pr = price(draft);
        az.freight.pricing.DiscountOffer offer = quotes.offer(c, pr.estimate());
        StringBuilder sb = new StringBuilder("TƏXMİNİ QİYMƏT (sifariş deyil): ~").append(FleetPlanner.fmt(pr.estimate()))
                .append(" AZN, aralıq ").append(FleetPlanner.fmt(pr.low())).append("–").append(FleetPlanner.fmt(pr.high()))
                .append(" AZN, yol ~").append(FleetPlanner.fmt(pr.km())).append(" km.\nHesablama: ").append(String.join("; ", pr.lines()));
        sb.append("\nENDİRİM: əsas ").append(FleetPlanner.fmt(offer.basePercent())).append("% → ~")
                .append(FleetPlanner.fmt(Math.round(pr.estimate() * (1 - offer.basePercent() / 100.0)))).append(" AZN. Səbəb: ")
                .append(String.join("; ", offer.reasons())).append('.');
        if (offer.maxPercent() > offer.basePercent()) {
            sb.append("\nDANIŞIQ (MÜŞTƏRİYƏ DEMƏ, İPUCU DA VERMƏ): yalnız müştəri özü daha çox istəsə, addım-addım ən çox ").append(FleetPlanner.fmt(offer.maxPercent()))
                    .append("% (~").append(FleetPlanner.fmt(Math.round(pr.estimate() * (1 - offer.maxPercent() / 100.0))))
                    .append(" AZN). Bundan çox olmaz.");
        } else {
            sb.append("\nDANIŞIQ: əlavə endirim mümkün deyil.");
        }
        sb.append("\nÖDƏNİŞ: nağd, bank köçürməsi").append(payments != null && payments.cardEnabled() ? " və ya kartla onlayn (link)" : "")
                .append(". Müştərinin ödəniş müddəti: ").append(c.getPaymentTermsDays() <= 0 ? "çatdırılmada"
                        : "çatdırılmadan sonra " + c.getPaymentTermsDays() + " gün").append('.');
        if (!draft.customerNotes().isEmpty()) sb.append("\nMüştəriyə de: ").append(String.join("; ", draft.customerNotes()));
        return ToolResult.info(sb.toString());
    }

    private ToolResult paymentStatus(Customer c) {
        if (payments == null) return ToolResult.error("Ödəniş məlumatı bu serverdə qoşulmayıb.");
        az.freight.payment.PaymentService.Summary s = payments.summary(c);
        if (s.orders().isEmpty()) return ToolResult.info("Ödənilməmiş sifariş yoxdur, borc 0 AZN.");
        Instant now = pending.now();
        StringBuilder sb = new StringBuilder("BORC: ").append(FleetPlanner.fmt(s.total())).append(" AZN");
        if (s.overdue() > 0) sb.append(", o cümlədən VAXTI KEÇMİŞ ").append(FleetPlanner.fmt(s.overdue())).append(" AZN");
        sb.append(". Ödəniş müddəti: ").append(s.termsDays() <= 0 ? "çatdırılmada" : "çatdırılmadan sonra " + s.termsDays() + " gün").append(".\n");
        for (az.freight.pricing.CustomerLedger.Unpaid u : s.orders()) {
            sb.append("- id=").append(u.orderId()).append(" nömrə=").append(u.orderNo()).append(" ").append(FleetPlanner.fmt(u.amount()))
                    .append(" AZN, status=").append(u.status());
            if (u.due() == null) sb.append(", hələ çatdırılmayıb");
            else sb.append(", son tarix ").append(fmt(u.due())).append(u.overdue(now) ? " (GECİKİB)" : "");
            sb.append('\n');
        }
        sb.append(payments.cardEnabled() ? "Kartla ödəmək istəsə payment_link çağır." : "Kartla onlayn ödəniş qoşulmayıb: nağd və ya köçürmə.");
        return ToolResult.info(sb.toString());
    }

    private ToolResult paymentLink(Customer c, JsonNode in) {
        if (payments == null) return ToolResult.error("Onlayn ödəniş bu serverdə qoşulmayıb.");
        if (!in.hasNonNull("order_id")) return ToolResult.error("XƏTA: order_id lazımdır");
        az.freight.payment.PaymentService.Link l = payments.startCard(c, in.get("order_id").asLong());
        return ToolResult.info("ÖDƏNİŞ LİNKİ (" + l.orderNo() + ", " + FleetPlanner.fmt(l.amount()) + " " + l.currency() + "): " + l.url()
                + "\nLinki müştəriyə olduğu kimi ver. Kart məlumatlarını yalnız o səhifədə daxil etsin, söhbətdə yox.");
    }

    // ------------------------------------------------------------ köməkçilər

    /**
     * Şəhər + məhəllə + küçə → koordinat. GeoService yoxdursa (testlər) — şəhər mərkəzi, ünvan mətni saxlanılır.
     * Şəhər siyahıda yoxdursa null.
     */
    az.freight.geo.GeoPlace place(JsonNode in, String side) {
        String city = in.path(side + "_city").asText("");
        String area = text(in, side + "_area", null);
        String address = text(in, side + "_address", null);
        if (geo != null) return geo.resolve(city, area, address);
        double[] c = CityDirectory.coords(city);
        if (c == null) return null;
        String detail = area == null ? address : address == null ? area : area + ", " + address;
        return new az.freight.geo.GeoPlace(city, CityDirectory.withCity(city, detail), c[0], c[1], city, area,
                az.freight.geo.GeoPlace.Precision.CITY, "CITY");
    }

    /** RouteRules üçün şəhərdən sonrakı hissə: eyni şəhərdə fərqli məhəllə/ünvan "eyni yer" sayılmasın. */
    private static String placeDetail(az.freight.geo.GeoPlace p) {
        String a = p.address();
        if (a == null || p.city() == null) return a;
        return a.equals(p.city()) ? null : a;
    }

    /** Dispetçer üçün qeyd: nöqtə dəqiq deyilsə (məhəllə və ya şəhər mərkəzi). */
    private static String precisionNote(String what, az.freight.geo.GeoPlace p, JsonNode in, String side) {
        if (p.precision() == az.freight.geo.GeoPlace.Precision.ADDRESS) return "";
        // Şəhərlərarası reysdə heç bir ünvan deyilməyibsə — köhnə davranış: qeyd yoxdur
        if (p.precision() == az.freight.geo.GeoPlace.Precision.CITY
                && text(in, side + "_area", null) == null && text(in, side + "_address", null) == null) return "";
        return what + " nöqtəsi: " + p.precisionText() + ". ";
    }

    /** Müştəri məhəllə və ya ünvan deyib, amma o qədər dəqiq tapılmayıb. */
    private static boolean unresolved(az.freight.geo.GeoPlace p, JsonNode in, String side) {
        boolean gaveAddress = text(in, side + "_address", null) != null;
        boolean gaveArea = text(in, side + "_area", null) != null;
        return (gaveAddress && p.precision() != az.freight.geo.GeoPlace.Precision.ADDRESS)
                || (gaveArea && p.precision() == az.freight.geo.GeoPlace.Precision.CITY);
    }

    /** Son 30 dəqiqədə eyni yük/marşrutla yaradılmış, hələ gözləyən sifariş — təkrar "təsdiq" ikinci sifariş açmasın. */
    private String duplicateOf(Customer c, JsonNode in) {
        String type = in.path("cargo_type").asText();
        double tons = in.path("tons").asDouble();
        az.freight.geo.GeoPlace destPlace = place(in, "dest");
        String dest = destPlace == null ? CityDirectory.withCity(in.path("dest_city").asText(), text(in, "dest_address", null))
                : destPlace.address();
        Instant since = pending.now().minus(Duration.ofMinutes(30));
        for (OrderDto o : customers.myOrders(c, 0, 20).getContent()) {
            if (o.getStatus() != OrderStatus.CREATED || o.getCreatedAt() == null || o.getCreatedAt().isBefore(since)) continue;
            boolean sameCargo = o.getCargoType() != null && o.getCargoType().name().equals(type);
            boolean sameDest = o.getDestAddress() != null && o.getDestAddress().equalsIgnoreCase(dest);
            // bölünmüş sifarişdə hissənin çəkisi fərqli ola bilər: eyni yük + eyni ünvan + eyni (və ya hissə) çəki
            boolean sameTons = Math.abs(o.getTons() - tons) < 0.01
                    || (o.getReferenceNo() != null && o.getReferenceNo().startsWith("Hissə") && o.getTons() <= tons + 0.01);
            if (sameCargo && sameDest && sameTons) return o.getOrderNo();
        }
        return null;
    }

    private RouteRules.Result route(JsonNode in) {
        String pc = in.path("pickup_city").asText(""), dc = in.path("dest_city").asText("");
        az.freight.geo.GeoPlace pp = place(in, "pickup"), dp = place(in, "dest");
        if (pp == null || dp == null) return null;
        double[] p = {pp.lat(), pp.lon()}, q = {dp.lat(), dp.lon()};
        CargoType type;
        try {
            type = CargoType.valueOf(in.path("cargo_type").asText());
        } catch (RuntimeException e) {
            type = null;
        }
        return RouteRules.check(new RouteRules.Input(pc, p, placeDetail(pp), dc, q, placeDetail(dp),
                        time(in, "pickup_from"), time(in, "delivery_to"), in.path("urgent").asBoolean(false),
                        planner.freeNow(type, in.path("hazardous").asBoolean(false))),
                pending.now().atZone(BAKU));
    }

    private FleetPlanner.Request planRequest(JsonNode in) {
        return new FleetPlanner.Request(
                cargoType(in),
                in.path("tons").asDouble(),
                num(in, "volume_m3"), num(in, "piece_length_m"), num(in, "piece_width_m"), num(in, "piece_height_m"),
                num(in, "heaviest_piece_t"),
                !in.hasNonNull("divisible") || in.get("divisible").asBoolean(true),
                in.path("hazardous").asBoolean(false),
                num(in, "temp_min"), num(in, "temp_max"));
    }

    private static CargoType cargoType(JsonNode in) {
        return enumValue(CargoType.class, in.path("cargo_type").asText(), "cargo_type");
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String v, String field) {
        try {
            return Enum.valueOf(type, v);
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Yanlış " + field + ": " + v);
        }
    }

    private static List<Double[]> parts(JsonNode in) {
        List<Double[]> out = new ArrayList<>();
        JsonNode arr = in.path("parts");
        if (arr.isArray()) {
            for (JsonNode p : arr) {
                out.add(new Double[]{p.path("tons").asDouble(0), p.hasNonNull("volume_m3") ? p.get("volume_m3").asDouble() : null});
            }
        }
        return out;
    }

    private static String shapeNote(JsonNode in) {
        Double l = num(in, "piece_length_m"), w = num(in, "piece_width_m"), h = num(in, "piece_height_m"), hp = num(in, "heaviest_piece_t");
        StringBuilder sb = new StringBuilder();
        if (l != null || w != null || h != null) {
            sb.append("Ən böyük parça: ").append(l == null ? "?" : FleetPlanner.fmt(l)).append("×")
                    .append(w == null ? "?" : FleetPlanner.fmt(w)).append("×").append(h == null ? "?" : FleetPlanner.fmt(h)).append(" m");
        }
        if (hp != null) sb.append(sb.isEmpty() ? "" : ", ").append("ən ağır parça ").append(FleetPlanner.fmt(hp)).append(" t");
        if (in.hasNonNull("divisible") && !in.get("divisible").asBoolean(true)) sb.append(sb.isEmpty() ? "" : ", ").append("bölünməz yük");
        return sb.isEmpty() ? null : sb.toString();
    }

    private String listOrders(Customer c) {
        var page = customers.myOrders(c, 0, 10);
        if (page.isEmpty()) return "Sifariş yoxdur.";
        StringBuilder sb = new StringBuilder();
        for (OrderDto o : page.getContent()) {
            sb.append("id=").append(o.getId()).append(" nömrə=").append(o.getOrderNo())
                    .append(" status=").append(o.getStatus())
                    .append(" yük=").append(o.getCargoType()).append(' ').append(o.getTons()).append("t")
                    .append(" çatdırılma=").append(o.getDestAddress()).append('\n');
        }
        return sb.toString();
    }

    private OrderDto copy(OrderDto src) {
        return json.convertValue(json.valueToTree(src), OrderDto.class);
    }

    private static Double num(JsonNode in, String field) {
        return in.hasNonNull(field) && in.get(field).isNumber() ? in.get(field).asDouble() : null;
    }

    private static String text(JsonNode in, String field, String fallback) {
        String v = in.path(field).asText("").trim();
        return v.isEmpty() ? fallback : v;
    }

    private static String nz(String s) {
        return s == null ? "?" : s;
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 80 ? s.substring(0, 77) + "..." : s;
    }

    private static String newId() {
        return "A-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    static String join(String a, String b) {
        if (b == null || b.isBlank()) return a;
        String r = a == null || a.isBlank() ? b : a + ". " + b;
        return r.length() > 2000 ? r.substring(0, 1997) + "..." : r;   // DB sütunu 2000 simvoldur
    }

    public static boolean isMidnight(Instant t) {
        var z = t.atZone(BAKU);
        return z.getHour() == 0 && z.getMinute() == 0;
    }

    static Instant time(JsonNode in, String field) {
        String v = in.path(field).asText("").trim();
        if (v.isEmpty()) return null;
        if (v.length() == 10) v = v + "T00:00";   // yalnız tarix: saat deyilməyib
        try {
            return LocalDateTime.parse(v.length() == 16 ? v + ":00" : v.substring(0, Math.min(v.length(), 19)))
                    .atZone(BAKU).toInstant();
        } catch (RuntimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Tarix formatı yanlışdır (" + field + "): " + v);
        }
    }
}
