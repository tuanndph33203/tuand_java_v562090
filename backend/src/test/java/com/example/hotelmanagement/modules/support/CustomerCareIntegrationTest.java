package com.example.hotelmanagement.modules.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.hotelmanagement.modules.booking.OperationsStore;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:customer_care;"
        + "MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerCareIntegrationTest {
    private static final String TICKETS = "/api/v1/support/tickets";
    private static final String STREAM = "/api/v1/notifications/stream";
    @Autowired MockMvc mvc;
    @Autowired OperationsStore db;
    @Autowired JsonMapper json;
    @Autowired PlatformTransactionManager transactions;

    record Account(long id, String email, String token) {}

    @Test
    void hotelContactIsPublic() throws Exception {
        mvc.perform(get("/api/v1/hotels/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").isNotEmpty())
                .andExpect(jsonPath("$.data.address").isNotEmpty())
                .andExpect(jsonPath("$.data.checkInTime").isNotEmpty())
                .andExpect(jsonPath("$.data.checkOutTime").isNotEmpty());
    }

    @Test
    void ticketTrackingIsPrivateAndStaffCanReplyInTheCms() throws Exception {
        var guest = register("care-owner", "0921000001");
        var other = register("care-other", "0921000002");
        var receptionist = register("care-reception", "0921000003");
        enableReception(receptionist);
        long booking = booking(guest);
        var payload = Map.of("category", "BOOKING", "priority", "NORMAL", "bookingId", booking,
                "subject", "Yêu cầu nôi em bé", "body", "Gia đình tôi cần một nôi.");
        mvc.perform(post(TICKETS)).andExpect(status().isUnauthorized());
        mvc.perform(auth(post(TICKETS), other).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload))).andExpect(status().isNotFound());

        var created = data(mvc.perform(auth(post(TICKETS), guest).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.status").value("OPEN"))
                .andExpect(jsonPath("$.data.ticket.bookingId").value(booking))
                .andExpect(jsonPath("$.data.messages[0].fromCustomer").value(true)));
        long ticket = created.path("ticket").path("id").asLong();
        assertThat(Instant.parse(created.path("ticket").path("createdAt").asText()))
                .isBeforeOrEqualTo(Instant.parse(created.path("messages").get(0).path("createdAt").asText()));
        assertThat(created.path("ticket").path("ticketCode").asText()).matches("TK\\d{6}[A-F0-9]{6}");
        String path = TICKETS + "/" + ticket;

        mvc.perform(auth(get(TICKETS).param("status", "ACTIVE"), guest))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(auth(get(TICKETS), other)).andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(auth(get(path), other)).andExpect(status().isNotFound());
        mvc.perform(auth(post(path + "/messages"), other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"Not my ticket\"}")).andExpect(status().isNotFound());
        mvc.perform(auth(patch(path + "/close"), other)).andExpect(status().isNotFound());
        db.insert("support_messages", "ticket_id,sender_user_id,body,is_internal",
                ticket, receptionist.id(), "Private staff note", true);

        var stream = mvc.perform(auth(get(STREAM), guest).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andExpect(header().string("Content-Type", "text/event-stream")).andReturn();
        var otherStream = mvc.perform(auth(get(STREAM), other).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted()).andReturn();
        assertThat(stream.getResponse().getContentAsString()).contains("event:init");
        var session = loginStaff(receptionist);
        mvc.perform(get("/admin/receptionist/support").session(session)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("TK")));
        var staffPath = "/admin/receptionist/support/" + ticket;
        mvc.perform(get(staffPath).session(session)).andExpect(status().isOk());
        mvc.perform(post(staffPath + "/messages").session(session).with(csrf())
                .param("body", "Khách sạn đã chuẩn bị nôi.")).andExpect(redirectedUrl(staffPath));
        assertThat(stream.getResponse().getContentAsString()).contains("event:notification", "SUPPORT_REPLIED");
        assertThat(otherStream.getResponse().getContentAsString()).doesNotContain("SUPPORT_REPLIED");

        mvc.perform(auth(get(path), guest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.status").value("WAITING_CUSTOMER"))
                .andExpect(jsonPath("$.data.messages.length()").value(2))
                .andExpect(jsonPath("$.data.messages[1].fromCustomer").value(false))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Private staff note"))));
        var notice = data(mvc.perform(auth(get("/api/v1/notifications"), guest)).andExpect(status().isOk()))
                .path("items").get(0);
        assertThat(notice.path("supportTicketId").asLong()).isEqualTo(ticket);
        mvc.perform(auth(patch("/api/v1/notifications/" + notice.path("id").asLong() + "/read"), guest))
                .andExpect(status().isOk());

        mvc.perform(auth(post(path + "/messages"), guest).contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"Cảm ơn khách sạn\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fromCustomer").value(true));
        mvc.perform(auth(get(path), guest)).andExpect(jsonPath("$.data.ticket.status").value("IN_PROGRESS"));
        for (int i = 0; i < 2; i++) mvc.perform(auth(patch(path + "/close"), guest)).andExpect(status().isOk());
        mvc.perform(auth(get(path), guest))
                .andExpect(jsonPath("$.data.ticket.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.ticket.closedAt").isNotEmpty());
        mvc.perform(auth(get(TICKETS).param("status", "DONE"), guest)).andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(auth(post(path + "/messages"), guest).contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"Ticket already closed\"}")).andExpect(status().isBadRequest());

        new TransactionTemplate(transactions).executeWithoutResult(ignored ->
                db.event("CARE:BOOKING:" + booking, "BOOKING_CONFIRMED", booking));
        assertThat(stream.getResponse().getContentAsString()).contains("BOOKING_CONFIRMED");
    }

    @Test
    void missingCustomerProfileIsProvisionedOnFirstRequest() throws Exception {
        var guest = register("care-missing", "0921000004");
        db.update("DELETE FROM customers WHERE user_id=?", guest.id());
        mvc.perform(auth(post(TICKETS), guest).contentType(MediaType.APPLICATION_JSON)
                .content("{\"category\":\"OTHER\",\"priority\":\"HIGH\","
                        + "\"subject\":\"Question for the hotel\",\"body\":\"What time is breakfast?\"}"))
                .andExpect(status().isOk());
        assertThat(db.count("SELECT COUNT(*) FROM customers WHERE user_id=?", guest.id())).isEqualTo(1);
    }

    @Test
    void streamRequiresBearerAndEnforcesTheAccountLimit() throws Exception {
        var guest = register("care-stream", "0921000005");
        mvc.perform(get(STREAM).param("token", guest.token())).andExpect(status().isUnauthorized());
        for (int i = 0; i < 4; i++)
            mvc.perform(auth(get(STREAM), guest).accept(MediaType.TEXT_EVENT_STREAM))
                    .andExpect(status().isOk()).andExpect(request().asyncStarted());
        mvc.perform(auth(get(STREAM), guest).accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isTooManyRequests());
    }

    private Account register(String name, String phone) throws Exception {
        String email = name + "@example.test";
        var account = data(mvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "phone", phone,
                        "fullName", name, "password", "StrongPass123")))).andExpect(status().isCreated()));
        return new Account(account.path("user").path("id").asLong(), email, account.path("accessToken").asText());
    }

    private void enableReception(Account staff) {
        db.update("""
                INSERT INTO user_roles(user_id,role_id)
                SELECT ?,id FROM roles WHERE code='RECEPTIONIST'
                """, staff.id());
    }

    private MockHttpSession loginStaff(Account staff) throws Exception {
        return (MockHttpSession) mvc.perform(post("/admin/login").with(csrf())
                .param("email", staff.email()).param("password", "StrongPass123"))
                .andExpect(redirectedUrl("/admin/receptionist")).andReturn().getRequest().getSession(false);
    }

    private long booking(Account guest) {
        return db.insert("bookings",
                "booking_code,customer_id,source,contact_name,contact_phone,deposit_policy_id,"
                        + "cancellation_policy_id,policy_snapshot",
                "BK-CARE-TEST", db.one("SELECT id FROM customers WHERE user_id=?", guest.id()).id("id"),
                "ONLINE", "Guest Test", "0921000001",
                db.one("SELECT id FROM deposit_policies WHERE code='CMS_NO_DEPOSIT'").id("id"),
                db.one("SELECT id FROM cancellation_policies WHERE code='CMS_FLEXIBLE'").id("id"), "{}");
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, Account guest) {
        return request.header("Authorization", "Bearer " + guest.token());
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }
}
