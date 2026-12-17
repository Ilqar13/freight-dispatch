package az.freight.support;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupportMessageRepository extends JpaRepository<SupportMessage, Long> {

    List<SupportMessage> findByTicketIdOrderByIdAsc(Long ticketId);

    Optional<SupportMessage> findFirstByTicketIdOrderByIdDesc(Long ticketId);

    Optional<SupportMessage> findFirstByTicketIdAndMediaIdAndMediaKind(Long ticketId, Long mediaId, String mediaKind);

    @Query("select count(m) from SupportMessage m where m.ticketId = :t and m.sender = :sender and m.id > :after")
    long countFrom(@Param("t") Long ticketId, @Param("sender") String sender, @Param("after") long afterId);

    @Query("select count(m) from SupportMessage m where m.ticketId = :t and m.sender = 'STAFF' and m.staffId = :s and m.createdAt >= :since")
    long countStaffSince(@Param("t") Long ticketId, @Param("s") Long staffId, @Param("since") java.time.Instant since);
}
