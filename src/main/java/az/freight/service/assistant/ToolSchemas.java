package az.freight.service.assistant;

import az.freight.enums.CargoType;
import az.freight.enums.PackageType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;

/** Köməkçi alətlərinin JSON sxemləri (Anthropic formatı: name, description, input_schema). */
public final class ToolSchemas {

    /** Şəhərdaxili dəqiqlik: məhəllə, rayon, qəsəbə, metro və ya obyekt (şəhərin özü yox). */
    static final String AREA_HINT = "Şəhər daxilində məhəllə / rayon / qəsəbə / metro / obyekt, müştəri dediyi kimi "
            + "(məs. Əhmədli, Nərimanov r., Bakıxanov, 28 May, Hava limanı). Şəhərin adını bura yazma. Bilinmirsə boş burax";


    private ToolSchemas() {
    }

    public static ArrayNode build(ObjectMapper json) {
        ArrayNode cities = json.createArrayNode();
        CityDirectory.names().forEach(cities::add);
        ArrayNode cargo = json.createArrayNode();
        Arrays.stream(CargoType.values()).forEach(t -> cargo.add(t.name()));
        ArrayNode pkg = json.createArrayNode();
        Arrays.stream(PackageType.values()).forEach(t -> pkg.add(t.name()));

        ObjectNode props = json.createObjectNode();
        props.set("pickup_city", enumProp(json, "Yükləmə şəhəri", cities));
        props.set("pickup_area", prop(json, "string", AREA_HINT));
        props.set("pickup_address", prop(json, "string", "Yükləmə ünvanı: küçə, bina, anbar adı (məs. \"Nizami küç. 5\"). Bilinmirsə boş burax"));
        props.set("dest_city", enumProp(json, "Çatdırılma şəhəri", cities));
        props.set("dest_area", prop(json, "string", AREA_HINT));
        props.set("dest_address", prop(json, "string", "Çatdırılma ünvanı: küçə, bina, anbar adı. Bilinmirsə boş burax"));
        props.set("cargo_type", enumProp(json, "Yükün növü", cargo));
        props.set("tons", prop(json, "number", "Çəki, ton"));
        props.set("description", prop(json, "string", "Yükün qısa təsviri"));
        props.set("urgent", prop(json, "boolean", "Təcili sifariş"));
        props.set("pickup_from", prop(json, "string", "Ən tez yükləmə vaxtı, Bakı vaxtı: 2026-11-25T09:00. Saat deyilməyibsə YALNIZ tarix: 2026-11-25 (gecə yarısı sayılmır). Heç nə deməyibsə boş burax"));
        props.set("pickup_to", prop(json, "string", "Ən gec yükləmə vaxtı, eyni format. Demədisə boş burax"));
        props.set("delivery_to", prop(json, "string", "Ən gec çatdırılma vaxtı, eyni format (saat yoxdursa yalnız tarix). Demədisə boş burax"));
        props.set("volume_m3", prop(json, "number", "Həcm m3"));
        props.set("packages_count", prop(json, "integer", "Qablaşdırma sayı"));
        props.set("package_type", enumProp(json, "Qablaşdırma növü (packages_count verilibsə mütləq)", pkg));
        props.set("hazardous", prop(json, "boolean", "Təhlükəli yük (ADR)"));
        props.set("un_number", prop(json, "string", "ADR yükü üçün UN nömrəsi"));
        props.set("temp_min", prop(json, "number", "Minimum temperatur °C"));
        props.set("temp_max", prop(json, "number", "Maksimum temperatur °C"));
        props.set("fragile", prop(json, "boolean", "Kövrək yük"));
        props.set("needs_loading_help", prop(json, "boolean", "Yükləmədə kömək lazımdır"));
        props.set("needs_unloading_help", prop(json, "boolean", "Boşaltmada kömək lazımdır"));
        props.set("special_instructions", prop(json, "string", "Xüsusi qeydlər"));
        cargoShape(json, props);
        ObjectNode partProps = json.createObjectNode();
        partProps.set("tons", prop(json, "number", "Bu hissənin çəkisi, ton"));
        partProps.set("volume_m3", prop(json, "number", "Bu hissənin həcmi m3 (məlumdursa)"));
        ObjectNode partSchema = json.createObjectNode().put("type", "object");
        partSchema.set("properties", partProps);
        partSchema.set("required", json.createArrayNode().add("tons"));
        ObjectNode parts = prop(json, "array", "Yük bir maşına sığmırsa: check_fleet-in təklif etdiyi hissələr (müştəri razılaşandan sonra). "
                + "Hər hissə ayrıca sifariş olur. Hissələrin cəmi tons-a bərabər olmalıdır");
        parts.set("items", partSchema);
        props.set("parts", parts);
        props.set("allow_duplicate", prop(json, "boolean",
                "Yalnız müştəri AÇIQ şəkildə eyni yükdən ikinci sifariş istəyəndə true (adətən göndərmə)"));
        props.set("special_transport", prop(json, "boolean",
                "Yük flotumuza uyğun deyil (check_fleet: MÜMKÜN DEYİL) və müştəri xüsusi/partnyor daşımaya razıdır"));

        ObjectNode schema = json.createObjectNode().put("type", "object");
        schema.set("properties", props);
        schema.set("required", json.createArrayNode().add("pickup_city").add("dest_city").add("cargo_type").add("tons"));

        ObjectNode checkProps = json.createObjectNode();
        checkProps.set("cargo_type", enumProp(json, "Yükün növü", cargo));
        checkProps.set("tons", prop(json, "number", "Ümumi çəki, ton"));
        checkProps.set("volume_m3", prop(json, "number", "Ümumi həcm m3 (məlumdursa)"));
        checkProps.set("hazardous", prop(json, "boolean", "Təhlükəli yük (ADR)"));
        checkProps.set("temp_min", prop(json, "number", "Minimum temperatur °C"));
        checkProps.set("temp_max", prop(json, "number", "Maksimum temperatur °C"));
        cargoShape(json, checkProps);
        checkProps.set("pickup_city", enumProp(json, "Yükləmə şəhəri (məlumdursa — marşrut və vaxt yoxlanılır)", cities));
        checkProps.set("pickup_area", prop(json, "string", AREA_HINT));
        checkProps.set("pickup_address", prop(json, "string", "Yükləmə ünvanı"));
        checkProps.set("dest_city", enumProp(json, "Çatdırılma şəhəri", cities));
        checkProps.set("dest_area", prop(json, "string", AREA_HINT));
        checkProps.set("dest_address", prop(json, "string", "Çatdırılma ünvanı"));
        checkProps.set("pickup_from", prop(json, "string", "Yükləmə vaxtı, Bakı vaxtı: 2026-11-25T09:00; saat yoxdursa yalnız tarix 2026-11-25"));
        checkProps.set("delivery_to", prop(json, "string", "Ən gec çatdırılma vaxtı, eyni format"));
        checkProps.set("urgent", prop(json, "boolean", "Təcili"));
        ObjectNode checkSchema = json.createObjectNode().put("type", "object");
        checkSchema.set("properties", checkProps);
        checkSchema.set("required", json.createArrayNode().add("cargo_type").add("tons"));

        ArrayNode tools = json.createArrayNode();
        ObjectNode emptySchema = json.createObjectNode().put("type", "object");
        emptySchema.set("properties", json.createObjectNode());
        tools.add(tool(json, "service_catalog", "Hansı yük növlərini, hansı həddə qədər (ton, həcm, uzunluq, temperatur, ADR) daşıdığımızı "
                + "və ümumi şərtləri qaytarır. Müştəri 'nə daşıyırsınız', 'imkanlarınız', 'mənim yüküm olar?' soruşanda və ya yeni "
                + "müştəri nə istədiyini dəqiq bilmədikdə çağır.", emptySchema));
        tools.add(tool(json, "check_fleet", "Yükün flotumuza uyğunluğunu yoxlayır: bir maşına sığırmı, neçə maşına/reysə bölünməlidir, "
                + "ümumiyyətlə mümkündürmü və nə təklif etmək olar. Sifariş yaratmır.", checkSchema));
        tools.add(tool(json, "create_order", "Sifariş LAYİHƏSİ hazırlayır (sifarişi hələ yaratmır): yoxlayır, lazım olsa hissələrə bölür "
                + "və müştəriyə göstəriləcək xülasəni qaytarır. Yeni dəyərlərlə yenidən çağırılsa köhnə layihəni əvəz edir.", schema));
        ObjectNode listSchema = json.createObjectNode().put("type", "object");
        listSchema.set("properties", json.createObjectNode());
        tools.add(tool(json, "list_my_orders", "Müştərinin son sifarişlərini və statuslarını qaytarır.", listSchema));
        ObjectNode cancelProps = json.createObjectNode();
        cancelProps.set("order_id", prop(json, "integer", "Sifarişin daxili id-si (list_my_orders-dən)"));
        cancelProps.set("reason", prop(json, "string", "Ləğv səbəbi"));
        ObjectNode cancelSchema = json.createObjectNode().put("type", "object");
        cancelSchema.set("properties", cancelProps);
        cancelSchema.set("required", json.createArrayNode().add("order_id"));
        tools.add(tool(json, "cancel_order", "Maşın təyin olunmamış (Gözləyir) sifarişin LƏĞV LAYİHƏSİNİ hazırlayır (hələ ləğv etmir). "
                + "Sonra müştəridən soruş və razılaşsa confirm_action çağır.", cancelSchema));
        ObjectNode confirmSchema = json.createObjectNode().put("type", "object");
        confirmSchema.set("properties", json.createObjectNode());
        tools.add(tool(json, "confirm_action", "Müştərinin əvvəlki cavabda gördüyü layihəni (sifariş və ya ləğv) icra edir. YALNIZ müştəri "
                + "son mesajında sadəcə razılaşanda çağır (\"bəli\", \"hə\", \"təsdiq edirəm\"). Server müştərinin cavabını özü yoxlayır.",
                confirmSchema));
        return tools;
    }

    /** Ən böyük parçanın ölçüsü/çəkisi və bölünə bilmə: check_fleet və create_order eyni sahələri işlədir. */
    private static void cargoShape(ObjectMapper json, ObjectNode props) {
        props.set("piece_length_m", prop(json, "number", "Ən böyük parçanın uzunluğu, m (məs. armatur, boru, texnika)"));
        props.set("piece_width_m", prop(json, "number", "Ən böyük parçanın eni, m"));
        props.set("piece_height_m", prop(json, "number", "Ən böyük parçanın hündürlüyü, m"));
        props.set("heaviest_piece_t", prop(json, "number", "Ən ağır tək parçanın çəkisi, ton"));
        props.set("divisible", prop(json, "boolean", "Yükü bir neçə maşına bölmək olarmı (default: true). Tək parça (texnika, transformator) üçün false"));
    }

    private static ObjectNode tool(ObjectMapper json, String name, String desc, ObjectNode schema) {
        ObjectNode t = json.createObjectNode().put("name", name).put("description", desc);
        t.set("input_schema", schema);
        return t;
    }

    private static ObjectNode prop(ObjectMapper json, String type, String desc) {
        return json.createObjectNode().put("type", type).put("description", desc);
    }

    private static ObjectNode enumProp(ObjectMapper json, String desc, ArrayNode values) {
        ObjectNode p = prop(json, "string", desc);
        p.set("enum", values);
        return p;
    }
}
