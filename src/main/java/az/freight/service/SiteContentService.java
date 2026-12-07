package az.freight.service;

import az.freight.dto.SiteContentDto;
import az.freight.entity.SiteContent;
import az.freight.repository.SiteContentRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Müştəri saytının məzmunu. Bazada hələ yoxdursa standart mətn qaytarılır. */
@Service
@RequiredArgsConstructor
public class SiteContentService {

    private static final Logger log = LoggerFactory.getLogger(SiteContentService.class);

    private final SiteContentRepository repository;
    private final ObjectMapper json;

    @Transactional(readOnly = true)
    public SiteContentDto get() {
        return repository.findById(SiteContent.ID).map(this::read).orElseGet(SiteContentService::defaults);
    }

    @Transactional
    public SiteContentDto save(SiteContentDto dto, String actor) {
        dto.setCompanyName(dto.getCompanyName().trim());
        dto.setHeroTitle(dto.getHeroTitle().trim());
        dto.setUpdatedAt(null);
        dto.setUpdatedBy(null);
        if (dto.getServices() == null) dto.setServices(new java.util.ArrayList<>());
        dto.getServices().removeIf(s -> s == null || s.getTitle() == null || s.getTitle().isBlank());

        SiteContent e = repository.findById(SiteContent.ID).orElseGet(SiteContent::new);
        try {
            e.setData(json.writeValueAsString(dto));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
        e.setUpdatedAt(Instant.now());
        e.setUpdatedBy(actor);
        return read(repository.save(e));
    }

    private SiteContentDto read(SiteContent e) {
        try {
            SiteContentDto d = json.readValue(e.getData(), SiteContentDto.class);
            if (d.getServices() == null) d.setServices(new java.util.ArrayList<>());
            d.setUpdatedAt(e.getUpdatedAt());
            d.setUpdatedBy(e.getUpdatedBy());
            return d;
        } catch (JsonProcessingException ex) {
            log.error("site_content oxunmadı, standart məzmun qaytarılır", ex);
            return defaults();
        }
    }

    static SiteContentDto defaults() {
        SiteContentDto d = new SiteContentDto();
        d.setCompanyName("Freight Dispatch");
        d.setHeroTitle("Yükünüzü vaxtında və təhlükəsiz çatdırırıq");
        d.setHeroSubtitle("Azərbaycan üzrə yük daşıma: tentli, soyuducu, sisternli, platforma və özüboşaldan maşınlar.");
        d.setAbout("Sifarişinizi onlayn verin, uyğun maşın avtomatik seçilsin, yükün gedişatını portalda izləyin.");
        d.setServices(List.of(
                item("Şəhərlərarası daşıma", "Bakıdan bütün regionlara və geri."),
                item("Soyuducu yük", "Temperatur nəzarəti ilə qida və dərman daşınması."),
                item("Ağır texnika", "Platforma ilə tikinti texnikası və avadanlıq.")));
        return d;
    }

    private static SiteContentDto.ServiceItem item(String title, String description) {
        SiteContentDto.ServiceItem i = new SiteContentDto.ServiceItem();
        i.setTitle(title);
        i.setDescription(description);
        return i;
    }
}
