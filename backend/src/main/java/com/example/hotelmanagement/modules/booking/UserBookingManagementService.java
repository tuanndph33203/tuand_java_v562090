package com.example.hotelmanagement.modules.booking;

import static com.example.hotelmanagement.modules.booking.OnlineBookingService.fields;
import static com.example.hotelmanagement.modules.booking.OperationsStore.*;

import com.example.hotelmanagement.common.exception.BusinessException;
import com.example.hotelmanagement.common.exception.ErrorCode;
import com.example.hotelmanagement.modules.booking.BookingChangeService.Change;
import com.example.hotelmanagement.modules.booking.BookingChangeService.Saved;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class UserBookingManagementService {
    private final OperationsStore db;
    private final OnlineBookingService online;
    private final BookingService bookings;
    private final BookingChangeService changes;

    public record Dates(
            Long bookingRoomId,
            LocalDate newCheckInDate,
            LocalDate newCheckOutDate,
            String reason,
            Long bookingVersion,
            BigDecimal expectedDifference) {
        Change change() {
            return new Change("CHANGE_DATES", newCheckInDate, newCheckOutDate, null);
        }
    }

    public record ChangeQuote(
            long bookingRoomId,
            LocalDate from,
            LocalDate until,
            long bookingVersion,
            BigDecimal difference,
            BigDecimal fee,
            String currency) {}

    public record ReviewInput(int rating, String comment) {}

    @PreAuthorize("hasAuthority('booking.change.request.own')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChangeQuote preview(long id, Dates input) {
        var booking = online.owned(id);
        var lineId = line(id, input.bookingRoomId());
        var review = changes.previewCustomer(booking, lineId, input.change());
        return new ChangeQuote(
                lineId,
                review.from(),
                review.until(),
                review.bookingVersion(),
                review.difference(),
                review.fee(),
                booking.s("currency"));
    }

    @PreAuthorize("hasAuthority('booking.change.request.own')")
    public Map<String, Object> request(long id, Dates input) {
        online.owned(id);
        var booking = bookings.lock(id);
        long line = line(id, input.bookingRoomId());
        db.require(input.bookingVersion() != null && input.expectedDifference() != null, "input");
        long request =
                changes.requestCustomer(
                        booking,
                        line,
                        input.change(),
                        input.reason(),
                        input.bookingVersion(),
                        input.expectedDifference());
        return changeView(db.one("SELECT * FROM booking_change_requests WHERE id=?", request));
    }

    private long line(long booking, Long selected) {
        var lines = bookings.lines(booking);
        if (selected == null && lines.size() == 1) return lines.get(0).id("id");
        return lines.stream()
                .filter(l -> Objects.equals(l.id("id"), selected))
                .findFirst()
                .orElseThrow(() -> new BusinessException("Vui lòng chọn phòng cần đổi lịch."))
                .id("id");
    }

    @PreAuthorize("hasAuthority('booking.read.own')")
    @Transactional(readOnly = true)
    public List<Map<String, Object>> requests(long id) {
        online.owned(id);
        return db
                .rows(
                        """
                SELECT r.* FROM booking_change_requests r
                JOIN customers c ON c.user_id=r.requested_by JOIN bookings b ON b.customer_id=c.id
                WHERE r.booking_id=? AND b.id=r.booking_id AND r.change_type='CHANGE_DATES'
                ORDER BY r.created_at DESC,r.id DESC
                """,
                        id)
                .stream()
                .map(this::changeView)
                .toList();
    }

    private Map<String, Object> changeView(Row request) {
        var saved = db.decode(request.s("requested_changes"), Saved.class);
        return fields(
                "id",
                request.id("id"),
                "bookingRoomId",
                request.id("booking_room_id"),
                "from",
                saved.change().from(),
                "until",
                saved.change().to(),
                "difference",
                saved.difference(),
                "fee",
                saved.fee(),
                "status",
                request.s("status"),
                "reason",
                request.s("reason"),
                "responseNote",
                request.s("response_note"),
                "createdAt",
                request.time("created_at"));
    }

    @PreAuthorize("hasAuthority('review.create.own')")
    public List<Map<String, Object>> review(long id, ReviewInput review) {
        online.owned(id);
        var order = db.lockBooking(id);
        db.require("CHECKED_OUT".equals(order.s("status")), "state");
        db.require(review.rating() >= 1 && review.rating() <= 5, "input");
        String comment = db.optional(review.comment(), 2000);
        if (db.count("SELECT COUNT(*) FROM reviews WHERE booking_id=?", id) != 0)
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Đơn này đã được đánh giá.");
        var completedRooms =
                bookings.lines(id).stream()
                        .filter(l -> "CHECKED_OUT".equals(l.s("status")))
                        .toList();
        db.require(!completedRooms.isEmpty(), "state");
        // The guest submits one review for the stay. Each room type contributes one rating.
        var reviewedTypes = new HashSet<Long>();
        for (var room : completedRooms) {
            if (reviewedTypes.add(room.id("room_type_id"))) {
                db.insert(
                        "reviews",
                        "booking_id,booking_room_id,customer_id,rating,comment,status",
                        id,
                        room.id("id"),
                        order.id("customer_id"),
                        review.rating(),
                        comment,
                        "PUBLISHED");
            }
        }
        return reviewRows(" AND v.booking_id=?", List.of(order.id("customer_id"), id));
    }

    @PreAuthorize("hasAuthority('review.create.own')")
    @Transactional(readOnly = true)
    public OnlineBookingService.Page<Map<String, Object>> reviews(int page, int size) {
        db.require(page >= 0 && size > 0 && size <= 100, "input");
        long customer = online.customer().id("id");
        long total =
                db.count(
                        "SELECT COUNT(DISTINCT booking_id) FROM reviews WHERE customer_id=?",
                        customer);
        var results =
                reviewRows(
                        """
                AND v.id=(SELECT MIN(x.id) FROM reviews x WHERE x.booking_id=v.booking_id AND x.customer_id=v.customer_id)
                ORDER BY v.created_at DESC,v.id DESC LIMIT ? OFFSET ?
                """,
                        List.of(customer, size, (long) page * size));
        return OnlineBookingService.page(results, total, page, size, null);
    }

    private List<Map<String, Object>> reviewRows(String tail, List<Object> args) {
        var hotel = db.settings();
        return db
                .rows(
                        """
                SELECT v.id,v.booking_id,v.rating,v.comment,v.status,v.created_at,
                       r.room_type_name_snapshot,
                       (SELECT image_url FROM room_type_images i WHERE i.room_type_id=r.room_type_id ORDER BY sort_order LIMIT 1) AS photo
                FROM reviews v JOIN booking_rooms r ON r.id=v.booking_room_id
                WHERE v.customer_id=?
                """
                                + tail,
                        args.toArray())
                .stream()
                .map(
                        r ->
                                fields(
                                        "id",
                                        r.id("id"),
                                        "bookingId",
                                        r.id("booking_id"),
                                        "rating",
                                        r.n("rating"),
                                        "reviewText",
                                        r.s("comment"),
                                        "createdAt",
                                        r.time("created_at"),
                                        "status",
                                        r.s("status"),
                                        "hotelName",
                                        hotel.s("name"),
                                        "hotelCity",
                                        hotel.s("address"),
                                        "hotelPhoto",
                                        r.s("photo"),
                                        "roomName",
                                        r.s("room_type_name_snapshot")))
                .toList();
    }
}
