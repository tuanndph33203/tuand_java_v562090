package com.example.hotelmanagement.modules.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.hotelmanagement.modules.hotel.service.HotelInventoryCoordinator;
import com.example.hotelmanagement.modules.invoice.InvoiceService;
import com.example.hotelmanagement.support.CmsTestData;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.*;
import java.util.*;

@SpringBootTest(
        properties = {
            "app.hotel.inventory-days=45",
            "spring.datasource.url=${MANAGEMENT_TEST_DB_URL:jdbc:h2:mem:user_booking_management;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE}"
        })
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserBookingManagementIntegrationTest {
    @TempDir static Path pdfs;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.invoice.directory", () -> pdfs.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationsStore db;
    @Autowired HotelInventoryCoordinator inventory;
    @Autowired PlatformTransactionManager tx;
    @Autowired InvoiceService invoices;
    @Autowired BookingChangeService changes;
    @Autowired JsonMapper json;
    long type;
    LocalDate arrival;
    String owner, other;

    @BeforeEach
    void setup() throws Exception {
        CmsTestData.clear(jdbc);
        owner = account("owner@example.test", "0912345678");
        other = account("other@example.test", "0912345679");
        arrival = inventory.today().plusDays(5);
        type = db.one("SELECT id FROM room_types WHERE code='STD'").id("id");
        db.update("UPDATE room_types SET base_price=1000000,is_active=TRUE WHERE id=?", type);
        long floor =
                db.insert("floors", "code,name,area_name,floor_number", "TEST", "Tầng 1", "A", 1);
        db.insert(
                "rooms",
                "room_number,room_type_id,floor_id,sell_from",
                "101",
                type,
                floor,
                inventory.today());
        new TransactionTemplate(tx)
                .executeWithoutResult(
                        status -> {
                            inventory.lock();
                            inventory.reconcile(List.of(type));
                        });
    }

    @Test
    void customerRequestsAReviewedDateChangeAndStaffApproves() throws Exception {
        long id = confirmed(arrival);
        String path = "/bookings/" + id;
        var dates =
                Map.of(
                        "newCheckInDate",
                        arrival.plusDays(3),
                        "newCheckOutDate",
                        arrival.plusDays(6));
        post(other, path + "/change-preview", dates).andExpect(status().isNotFound());
        var quote =
                data(
                        post(owner, path + "/change-preview", dates)
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.difference").value(1000000))
                                .andExpect(jsonPath("$.data.targetRoom").doesNotExist()));
        var request = new HashMap<String, Object>(dates);
        request.put("reason", "Dời lịch công tác");
        request.put("bookingVersion", quote.path("bookingVersion").asLong());
        request.put("expectedDifference", 0);
        post(owner, path + "/change-request", request).andExpect(status().isConflict());
        request.put("expectedDifference", quote.path("difference").decimalValue());
        long key =
                data(post(owner, path + "/change-request", request)
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.status").value("PENDING")))
                        .path("id")
                        .asLong();
        assertThat(
                        data(post(owner, path + "/change-request", request)
                                        .andExpect(status().isOk()))
                                .path("id")
                                .asLong())
                .isEqualTo(key);
        get(other, path + "/change-requests").andExpect(status().isNotFound());
        assertThat(
                        db.count(
                                "SELECT COUNT(*) FROM outbox_events WHERE event_key=?",
                                "CHANGE-REQUEST:" + key))
                .isOne();
        get(owner, path).andExpect(jsonPath("$.data.checkInDate").value(arrival.toString()));
        asStaff("booking.update.any", () -> changes.decide(id, key, true, "Duyệt yêu cầu khách"));
        get(owner, path + "/change-requests")
                .andExpect(jsonPath("$.data[0].status").value("APPROVED"));
        get(owner, path)
                .andExpect(jsonPath("$.data.checkInDate").value(arrival.plusDays(3).toString()));
    }

    @Test
    void listsRealStayStatesAndProtectsInvoicePdfReviewAndRebook() throws Exception {
        long upcoming = confirmed(arrival);
        long completed = confirmed(arrival.plusDays(5));
        String path = "/bookings/" + completed;
        post(owner, path + "/reviews", Map.of("rating", 5)).andExpect(status().isBadRequest());
        get(owner, path + "/invoice").andExpect(status().isNotFound());
        db.update(
                "UPDATE booking_rooms SET status='CHECKED_OUT',check_in_date=?,check_out_date=?"
                    + " WHERE booking_id=?",
                arrival.minusDays(9),
                arrival.minusDays(7),
                completed);
        db.update("UPDATE bookings SET status='CHECKED_OUT' WHERE id=?", completed);
        long cancelled = confirmed(arrival.plusDays(10));
        post(owner, "/bookings/" + cancelled + "/cancel", Map.of("reason", "Đổi kế hoạch"))
                .andExpect(status().isOk());
        get(owner, "/users/myBookings?tab=UPCOMING")
                .andExpect(jsonPath("$.data.content[0].id").value(upcoming));
        get(owner, "/users/myBookings?tab=COMPLETED")
                .andExpect(jsonPath("$.data.content[0].id").value(completed));
        get(owner, "/users/myBookings?tab=CANCELLED")
                .andExpect(jsonPath("$.data.content[0].id").value(cancelled));
        get(owner, "/users/myBookings?tab=ALL")
                .andExpect(jsonPath("$.data.totalElements").value(3));
        asStaff("invoice.manage", () -> invoices.issue(completed, "Đường Trần Hưng Đạo", null));
        get(other, path + "/invoice").andExpect(status().isNotFound());
        get(other, path + "/invoice/pdf").andExpect(status().isNotFound());
        get(owner, path + "/invoice")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2000000))
                .andExpect(jsonPath("$.data.lines.length()").value(2));
        var pdf =
                get(owner, path + "/invoice/pdf")
                        .andExpect(status().isOk())
                        .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                        .andReturn()
                        .getResponse();
        assertThat(pdf.getHeader("Content-Disposition")).contains("HD_BK");
        try (var document = PDDocument.load(pdf.getContentAsByteArray())) {
            assertThat(new PDFTextStripper().getText(document)).contains("Đường Trần Hưng Đạo");
        }
        post(other, path + "/reviews", Map.of("rating", 5)).andExpect(status().isNotFound());
        post(owner, path + "/reviews", Map.of("rating", 5, "comment", "Phòng rất sạch"))
                .andExpect(status().isCreated());
        post(owner, path + "/reviews", Map.of("rating", 4)).andExpect(status().isBadRequest());
        get(owner, "/users/myReviews")
                .andExpect(jsonPath("$.data.content[0].reviewText").value("Phòng rất sạch"));
        get(other, "/users/myReviews").andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/v1/hotels/" + type + "/info"))
                .andExpect(jsonPath("$.data.rooms[0].averageRating").value(5));
        var dates =
                Map.of(
                        "newCheckInDate",
                        arrival.plusDays(15),
                        "newCheckOutDate",
                        arrival.plusDays(17));
        var quote = data(post(owner, path + "/rebook-preview", dates).andExpect(status().isOk()));
        var input = new HashMap<String, Object>(dates);
        input.put("requestKey", UUID.randomUUID().toString());
        input.put("expectedTotal", quote.path("totalAmount").decimalValue());
        post(other, path + "/rebook", input).andExpect(status().isNotFound());
        var rebook =
                data(
                        post(owner, path + "/rebook", input)
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.data.bookingStatus").value("PENDING"))
                                .andExpect(
                                        jsonPath("$.data.specialRequests")
                                                .value("Phòng yên tĩnh")));
        long created = rebook.path("id").asLong();
        assertThat(created).isNotEqualTo(completed);
        assertThat(
                        db.one("SELECT rebooked_from_id FROM bookings WHERE id=?", created)
                                .id("rebooked_from_id"))
                .isEqualTo(completed);
        assertThat(
                        data(post(owner, path + "/rebook", input).andExpect(status().isOk()))
                                .path("id")
                                .asLong())
                .isEqualTo(created);
    }

    private long confirmed(LocalDate start) throws Exception {
        var rooms =
                List.of(
                        Map.of(
                                "typeId",
                                type,
                                "from",
                                start,
                                "to",
                                start.plusDays(2),
                                "adults",
                                1,
                                "children",
                                0));
        var quoted =
                data(
                        post(owner, "/bookings/quote", Map.of("rooms", rooms))
                                .andExpect(status().isOk()));
        var total = quoted.path("totalAmount").decimalValue();
        var created =
                data(
                        post(
                                        owner,
                                        "/bookings/init",
                                        Map.of(
                                                "rooms",
                                                rooms,
                                                "requestKey",
                                                UUID.randomUUID().toString(),
                                                "expectedTotal",
                                                total,
                                                "specialRequests",
                                                "Phòng yên tĩnh"))
                                .andExpect(status().isOk()));
        long id = created.path("id").asLong();
        post(
                        owner,
                        "/bookings/" + id + "/payments",
                        Map.of("provider", "SANDBOX", "expectedTotal", total, "expectedDeposit", 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookingStatus").value("CONFIRMED"));
        return id;
    }

    private String account(String email, String phone) throws Exception {
        return data(post(
                                null,
                                "/auth/register",
                                Map.of(
                                        "fullName",
                                        "Khách StayNest",
                                        "email",
                                        email,
                                        "phone",
                                        phone,
                                        "password",
                                        "OnlinePass123"))
                        .andExpect(status().isCreated()))
                .path("accessToken")
                .asString();
    }

    private ResultActions post(String token, String path, Object body) throws Exception {
        var req =
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/v1" + path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    private ResultActions get(String token, String path) throws Exception {
        return mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/v1" + path)
                        .header("Authorization", "Bearer " + token));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }

    private void asStaff(String authority, Runnable work) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(
                                "staff", "", List.of(new SimpleGrantedAuthority(authority))));
        try {
            work.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
