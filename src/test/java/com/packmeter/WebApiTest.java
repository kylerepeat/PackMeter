package com.packmeter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.packmeter.domain.PackageType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.OffsetDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class WebApiTest extends ServiceTestBase {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private com.packmeter.service.BillingService billingService;

    private final ObjectMapper json = new ObjectMapper();

    private long accountId;

    @BeforeEach
    void setUpWeb() {
        cleanAll();
        accountId = newAccount();
        addPackage(accountId, PackageType.FREE_TRIAL, 100, OffsetDateTime.now().plusDays(7));
        addPackage(accountId, PackageType.PERMANENT, 400, null);
        addPostpaid(accountId, 500);
    }

    @Test
    @DisplayName("full HTTP freeze -> settle -> reconciliation journey")
    void httpJourney() throws Exception {
        // Freeze 150: trial 100 + permanent 50.
        MvcResult freezeResult = mockMvc.perform(post("/api/billing/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-1",
                                "accountId", accountId,
                                "estimatedQty", 150))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"))
                .andExpect(jsonPath("$.splits.length()").value(2))
                .andReturn();
        JsonNode freezeBody = json.readTree(freezeResult.getResponse().getContentAsString());
        assertEquals(150, freezeBody.get("affectedQty").asInt());

        // Idempotent replay over HTTP returns the same request, no extra freeze.
        mockMvc.perform(post("/api/billing/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-1",
                                "accountId", accountId,
                                "estimatedQty", 150))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.splits.length()").value(2));

        // Settle with 120 -> 30 refunded to permanent.
        mockMvc.perform(post("/api/billing/settle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-1",
                                "finalQty", 120))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andExpect(jsonPath("$.finalQty").value(120));

        // Reconciliation balances.
        mockMvc.perform(get("/api/reconciliation/accounts/" + accountId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountBalanced").value(true))
                .andExpect(jsonPath("$.dayConsumed").value(120))
                .andExpect(jsonPath("$.dayRefunded").value(30));

        // Account snapshot exposes the packages.
        mockMvc.perform(get("/api/accounts/" + accountId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.packages.length()").value(3));
    }

    @Test
    @DisplayName("over-capacity freeze returns 409 with a clear message")
    void httpConflict() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/billing/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-big",
                                "accountId", accountId,
                                "estimatedQty", 9999))))
                .andExpect(status().isConflict())
                .andReturn();
        assertTrue(result.getResponse().getContentAsString().contains("insufficient balance"));
    }

    @Test
    @DisplayName("late settlement after release returns 409")
    void httpLateSettlementRejected() throws Exception {
        mockMvc.perform(post("/api/billing/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-late",
                                "accountId", accountId,
                                "estimatedQty", 10,
                                "expireAtEpochSecond",
                                OffsetDateTime.now().minusSeconds(1).toEpochSecond()))))
                .andExpect(status().isOk());

        billingServiceRelease("web-late");

        mockMvc.perform(post("/api/billing/settle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "requestId", "web-late",
                                "finalQty", 10))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("released after timeout")));
    }

    @Test
    @DisplayName("validation error returns 400")
    void httpValidation() throws Exception {
        mockMvc.perform(post("/api/billing/freeze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }

    private void billingServiceRelease(String requestId) {
        billingService.release(requestId, true);
    }
}
