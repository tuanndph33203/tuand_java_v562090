package com.example.hotelmanagement.modules.support;

import static com.example.hotelmanagement.modules.booking.OperationsStore.ts;

import com.example.hotelmanagement.common.exception.*;
import com.example.hotelmanagement.common.pagination.PageResponse;
import com.example.hotelmanagement.modules.booking.OperationsStore;
import com.example.hotelmanagement.modules.booking.OperationsStore.Row;
import com.example.hotelmanagement.modules.notification.service.CustomerNotificationPublisher;
import com.example.hotelmanagement.modules.notification.service.CustomerNotificationService.Notice;
import com.example.hotelmanagement.modules.reception.ReceptionOutboxDispatcher;
import com.example.hotelmanagement.modules.user.repository.UserRepository;
import com.example.hotelmanagement.modules.user.service.ProfileProvisioningService;

import jakarta.validation.constraints.*;

import lombok.RequiredArgsConstructor;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class CustomerSupportService {
    private final OperationsStore db;
    private final UserRepository users;
    private final ProfileProvisioningService profiles;
    private final ApplicationEventPublisher events;

    public enum Category { BOOKING, PAYMENT, ROOM, OTHER }
    public enum Priority { NORMAL, HIGH, URGENT }
    public enum Filter { ALL, ACTIVE, DONE, OPEN, IN_PROGRESS, WAITING_CUSTOMER, RESOLVED, CLOSED }

    public record Create(
            @NotNull Category category,
            @Positive Long bookingId,
            @NotNull Priority priority,
            @NotBlank @Size(min = 5, max = 200) String subject,
            @NotBlank @Size(max = 4000) String body) {}
    public record Reply(@NotBlank @Size(max = 4000) String body) {}
    public record Ticket(
            long id, String ticketCode, Long bookingId, String bookingCode, String subject,
            String category, String priority, String status, Instant createdAt, Instant updatedAt,
            Instant closedAt, String customerName) {}
    public record Message(
            long id, String senderName, boolean fromCustomer, String body, Instant createdAt) {}
    public record Detail(Ticket ticket, List<Message> messages) {}

    private static final DateTimeFormatter CODE_DATE = DateTimeFormatter.ofPattern("yyMMdd");
    private static final String TICKETS = """
            FROM support_tickets t JOIN customers c ON c.id=t.customer_id
            LEFT JOIN bookings b ON b.id=t.booking_id
            """;
    private static final String SELECT = """
            SELECT t.*,c.user_id,c.full_name AS customer_name,b.booking_code
            """;
    private static final String CUSTOMER = "hasAuthority('support.manage.own')";
    private static final String STAFF = "hasAuthority('support.manage') and hasAnyRole('ADMIN','RECEPTIONIST')";

    @PreAuthorize(CUSTOMER)
    public Detail create(Create input) {
        long actor = db.actor();
        long customer = provision(actor);
        Long booking = input.bookingId();
        if (booking != null && db.count(
                "SELECT COUNT(*) FROM bookings WHERE id=? AND customer_id=?", booking, customer) == 0)
            throw new ResourceNotFoundException("Booking", booking);
        String subject = input.subject().strip();
        if (subject.length() < 5)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Subject must be at least 5 characters.");
        long id = insertTicket(input, customer, subject);
        long message = insertMessage(id, input.body());
        notifyStaff(detailRow(id, actor, false), message, "SUPPORT_CREATED");
        return detailOf(id, actor);
    }

    @PreAuthorize(CUSTOMER)
    @Transactional(readOnly = true)
    public PageResponse<Ticket> list(Filter status, int page, int size) {
        return page(db.actor(), status, page, size);
    }

    @PreAuthorize(CUSTOMER)
    @Transactional(readOnly = true)
    public Detail detail(long id) {
        return detailOf(id, db.actor());
    }

    @PreAuthorize(CUSTOMER)
    public Message reply(long id, Reply input) {
        long actor = db.actor();
        Row row = detailRow(id, actor, true);
        requireReplyable(row);
        long message = insertMessage(id, input.body());
        updateStatus(id, "IN_PROGRESS");
        notifyStaff(row, message, "SUPPORT_CUSTOMER_REPLY");
        return message(id, message, actor);
    }

    @PreAuthorize(CUSTOMER)
    public void close(long id) {
        Row row = detailRow(id, db.actor(), true);
        if (!"CLOSED".equals(row.s("status"))) {
            var now = ts(Instant.now());
            db.update("UPDATE support_tickets SET status='CLOSED',closed_at=?,updated_at=? WHERE id=?",
                    now, now, id);
        }
    }

    @PreAuthorize(STAFF)
    @Transactional(readOnly = true)
    public PageResponse<Ticket> staffList(Filter status, int page) {
        return page(null, status, page, 20);
    }

    @PreAuthorize(STAFF)
    @Transactional(readOnly = true)
    public Detail staffDetail(long id) {
        return detailOf(id, null);
    }

    @PreAuthorize(STAFF)
    public void staffReply(long id, Reply input, boolean resolve) {
        Row row = detailRow(id, null, true);
        requireReplyable(row);
        long message = insertMessage(id, input.body());
        updateStatus(id, resolve ? "RESOLVED" : "WAITING_CUSTOMER");
        Long customerUser = row.id("user_id");
        if (customerUser == null) return;
        Instant now = Instant.now();
        String type = "SUPPORT_REPLIED";
        String title = "Khách sạn đã phản hồi yêu cầu hỗ trợ";
        String body = row.s("ticket_code") + " · " + row.s("subject");
        long notice = db.insert("notifications",
                "user_id,booking_id,support_ticket_id,deduplication_key,type,title,body,created_at",
                customerUser, row.id("booking_id"), id, "CUSTOMER:SUPPORT:" + message, type, title, body, ts(now));
        events.publishEvent(new CustomerNotificationPublisher.Delivery(customerUser,
                new Notice(notice, row.id("booking_id"), id, type, title, body, null, now)));
    }

    private long provision(long actor) {
        var customer = db.rows("SELECT id FROM customers WHERE user_id=?", actor);
        if (!customer.isEmpty()) return customer.get(0).id("id");
        profiles.provision(users.lockById(actor)
                .orElseThrow(() -> new ResourceNotFoundException("User", actor)));
        return db.one("SELECT id FROM customers WHERE user_id=?", actor).id("id");
    }

    private long insertTicket(Create input, long customer, String subject) {
        for (int attempt = 0; attempt < 4; attempt++) {
            String code = "TK" + db.today().format(CODE_DATE)
                    + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
            try {
                var now = ts(Instant.now());
                return db.insert("support_tickets",
                        "ticket_code,customer_id,booking_id,subject,category,priority,created_at,updated_at",
                        code, customer, input.bookingId(), subject, input.category().name(), input.priority().name(), now, now);
            } catch (DuplicateKeyException collision) {
                if (attempt == 3) throw collision;
            }
        }
        throw new IllegalStateException("Could not assign a support ticket code");
    }

    private PageResponse<Ticket> page(Long owner, Filter status, int page, int size) {
        var pagination = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(50, size)));
        var args = new ArrayList<>();
        var where = new StringBuilder(" WHERE 1=1");
        if (owner != null) {
            where.append(" AND c.user_id=?");
            args.add(owner);
        }
        switch (status) {
            case ALL -> {}
            case ACTIVE -> where.append(" AND t.status IN ('OPEN','IN_PROGRESS','WAITING_CUSTOMER')");
            case DONE -> where.append(" AND t.status IN ('RESOLVED','CLOSED')");
            default -> {
                where.append(" AND t.status=?");
                args.add(status.name());
            }
        }
        long total = db.count("SELECT COUNT(*) " + TICKETS + where, args.toArray());
        args.add(pagination.getPageSize());
        args.add(pagination.getOffset());
        var rows = db.rows(SELECT + TICKETS + where + " ORDER BY t.updated_at DESC,t.id DESC LIMIT ? OFFSET ?",
                args.toArray());
        return PageResponse.from(new PageImpl<>(rows, pagination, total), this::ticket);
    }

    private Row detailRow(long id, Long owner, boolean lock) {
        // Lock only the ticket row; every reply and close serializes on this row.
        var rows = owner == null
                ? db.rows("SELECT t.id FROM support_tickets t WHERE t.id=?" + (lock ? " FOR UPDATE" : ""), id)
                : db.rows("""
                        SELECT t.id FROM support_tickets t
                        WHERE t.id=? AND t.customer_id=(SELECT id FROM customers WHERE user_id=?)
                        """ + (lock ? " FOR UPDATE" : ""), id, owner);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Support ticket", id);
        return db.one(SELECT + TICKETS + " WHERE t.id=?", id);
    }

    private Ticket ticket(Row row) {
        return new Ticket(row.id("id"), row.s("ticket_code"), row.id("booking_id"), row.s("booking_code"),
                row.s("subject"), row.s("category"), row.s("priority"), row.s("status"),
                row.time("created_at"), row.time("updated_at"), row.time("closed_at"), row.s("customer_name"));
    }

    private Detail detailOf(long id, Long owner) {
        Row row = detailRow(id, owner, false);
        var messages = db.rows("""
                SELECT m.*,u.full_name FROM support_messages m JOIN users u ON u.id=m.sender_user_id
                WHERE m.ticket_id=? AND m.is_internal=false ORDER BY m.id
                """, id).stream().map(m -> asMessage(m, row.id("user_id"))).toList();
        return new Detail(ticket(row), messages);
    }

    private Message message(long ticket, long id, long owner) {
        return asMessage(db.one("""
                SELECT m.*,u.full_name FROM support_messages m JOIN users u ON u.id=m.sender_user_id
                WHERE m.ticket_id=? AND m.id=? AND m.is_internal=false
                """, ticket, id), owner);
    }

    private Message asMessage(Row row, Long owner) {
        return new Message(row.id("id"), row.s("full_name"),
                Objects.equals(row.id("sender_user_id"), owner), row.s("body"), row.time("created_at"));
    }

    private long insertMessage(long ticket, String body) {
        return db.insert("support_messages", "ticket_id,sender_user_id,body,is_internal,created_at",
                ticket, db.actor(), db.required(body, 4000), false, ts(Instant.now()));
    }

    private void requireReplyable(Row row) {
        if (Set.of("RESOLVED", "CLOSED").contains(row.s("status")))
            throw new BusinessException("Yêu cầu đã kết thúc.");
    }

    private void updateStatus(long id, String status) {
        var now = ts(Instant.now());
        db.update("UPDATE support_tickets SET status=?,updated_at=?,resolved_at=? WHERE id=?",
                status, now, "RESOLVED".equals(status) ? now : null, id);
    }

    private void notifyStaff(Row ticket, long message, String type) {
        var now = ts(Instant.now());
        int count = db.update("""
                INSERT INTO notifications(user_id,booking_id,support_ticket_id,deduplication_key,type,title,body,created_at)
                SELECT u.id,?,?,CONCAT(?,u.id),?,?,?,?
                FROM users u WHERE u.status='ACTIVE' AND (u.locked_until IS NULL OR u.locked_until<=?)
                AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id
                  WHERE ur.user_id=u.id AND r.code IN ('ADMIN','RECEPTIONIST'))
                AND EXISTS (SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id
                 JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=u.id AND p.code='support.manage')
                """, ticket.id("booking_id"), ticket.id("id"), "RECEPTION:SUPPORT:" + message + ":",
                "RECEPTION_" + type, ticket.s("ticket_code"), ticket.s("subject"), now, now);
        if (count > 0) events.publishEvent(new ReceptionOutboxDispatcher.Refresh());
    }
}
