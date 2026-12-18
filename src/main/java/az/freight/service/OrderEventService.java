package az.freight.service;

import az.freight.event.OrderEventLoggedEvent;
import az.freight.factory.PageRequestFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.context.ApplicationEventPublisher;
import az.freight.dto.OrderEventDto;
import az.freight.entity.OrderEvent;
import az.freight.enums.OrderEventType;
import az.freight.mapper.OrderEventMapper;
import az.freight.repository.OrderEventRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Sifariş tarixçəsi (sürücü, dispetçer və müştəri bunu görür). */
@Service
@RequiredArgsConstructor
public class OrderEventService {

    private final OrderEventRepository repository;
    private final OrderEventMapper mapper;
    private final ApplicationEventPublisher publisher;

    @Transactional
    public void log(Long orderId, OrderEventType type, String message, String actor) {
        OrderEvent e = new OrderEvent();
        e.setOrderId(orderId);
        e.setType(type);
        e.setMessage(cut(message, 1000));
        e.setActor(cut(actor, 100));
        repository.save(e);
        // Commit-dən sonra NotificationService bildirişə çevirir (tranzaksiya geri qaytarılsa, heç nə getmir)
        publisher.publishEvent(new OrderEventLoggedEvent(e.getId(), orderId, type, e.getMessage(), e.getActor()));
    }

    /** Ən yeni hadisələr əvvəldə, səhifə-səhifə (size ən çoxu 100). */
    @Transactional(readOnly = true)
    public Page<OrderEventDto> page(Long orderId, int page, int size) {
        var req = PageRequestFactory.of(page, size, null, java.util.Set.of("id"), "id", Sort.Direction.DESC);
        return repository.findByOrderId(orderId, req).map(mapper::toDto);
    }

    /** Sürücü reys kartı üçün: ən yeni 50 hadisə. */
    @Transactional(readOnly = true)
    public List<OrderEventDto> list(Long orderId) {
        return page(orderId, 0, PageRequestFactory.DEFAULT_SIZE).getContent();
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
