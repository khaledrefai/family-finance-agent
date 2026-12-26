package ae.familyfinance.core.accounts;

import ae.familyfinance.core.support.DemoFamily;
import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A parent corrects a saved payment (khaled 2026-12-26: an old debt paid off was saved under Eating out by mistake):
 * its budget, amount, date, shop and box. Budgets, box balances and bills follow, because they are worked out from
 * the payments.
 */
@AutoConfigureMockMvc
class ChangePaymentIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private ResultActions patchJson(String url, String token, String body) throws Exception {
        return mvc.perform(patch(url).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long balance(String token, String id) throws Exception {
        for (JsonNode a : read(mvc.perform(get("/api/accounts").header("Authorization", token)).andExpect(status().isOk()))) {
            if (a.get("id").asText().equals(id)) {
                return a.get("balance").get("minor").asLong();
            }
        }
        throw new AssertionError("no account " + id);
    }

    private long spent(String paymentId, String category) {
        return jdbc.queryForObject("""
                SELECT COALESCE(sum(t.amount_minor), 0) FROM ledger_transaction t
                WHERE t.family_id = (SELECT family_id FROM ledger_transaction WHERE id = ?::uuid) AND t.category = ?
                """, Long.class, paymentId, category);
    }

    private JsonNode cashflow(String token) throws Exception {
        return read(mvc.perform(get("/api/plan/cashflow").header("Authorization", token)).andExpect(status().isOk()));
    }

    @Test
    void an_old_debt_saved_under_eating_out_moves_to_paying_off_a_debt_and_boxes_follow() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Khalid","username":"chg%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"ENBD","balance":"30000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();
        String cash = read(postJson("/api/accounts", t, """
                {"kind":"CASH","balance":"2000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();

        String id = read(postJson("/api/payments", t, """
                {"amount":"1200","description":"Restaurant: old debt to Ahmed","category":"EATING_OUT","paidFromAccountId":"%s"}"""
                .formatted(bank)).andExpect(status().isCreated())).get("id").asText();
        assertThat(spent(id, "EATING_OUT")).isEqualTo(120000);
        assertThat(balance(t, bank)).isEqualTo(3000000 - 120000);

        // The edit screen reads it back
        JsonNode e = read(mvc.perform(get("/api/payments/" + id).header("Authorization", t)).andExpect(status().isOk()));
        assertThat(e.get("category").asText()).isEqualTo("EATING_OUT");
        assertThat(e.get("fullEdit").asBoolean()).isTrue();
        assertThat(e.get("canDelete").asBoolean()).isTrue();
        assertThat(e.get("move").asBoolean()).isFalse();

        // Wrong budget: it was paying off a debt. Eating out drops, the bank is the same
        JsonNode changed = read(patchJson("/api/payments/" + id, t, """
                {"category":"DEBT","description":"Old debt to Ahmed","merchant":"Ahmed"}""").andExpect(status().isOk()));
        assertThat(changed.get("category").asText()).isEqualTo("DEBT");
        assertThat(spent(id, "EATING_OUT")).isZero();
        assertThat(spent(id, "DEBT")).isEqualTo(120000);
        assertThat(balance(t, bank)).isEqualTo(3000000 - 120000);

        // Really 1,000, and paid in cash: the bank gets its money back and the cash box drops
        changed = read(patchJson("/api/payments/" + id, t, """
                {"amount":"1000","paidFromAccountId":"%s"}""".formatted(cash))
                .andExpect(status().isOk()));
        assertThat(changed.get("paidFrom").asText()).isEqualTo("Cash at home");
        assertThat(balance(t, bank)).isEqualTo(3000000);
        assertThat(balance(t, cash)).isEqualTo(200000 - 100000);

        // Paid yesterday: before the cash was counted today, so today's typed cash already has it
        changed = read(patchJson("/api/payments/" + id, t, "{\"occurredOn\":\"%s\"}".formatted(today.minusDays(1)))
                .andExpect(status().isOk()));
        assertThat(changed.get("occurredOn").asText()).isEqualTo(today.minusDays(1).toString());
        assertThat(balance(t, cash)).isEqualTo(200000);
        patchJson("/api/payments/" + id, t, "{\"occurredOn\":\"%s\"}".formatted(today)).andExpect(status().isOk());

        // More than the cash box had is still saved, with a plain warning
        changed = read(patchJson("/api/payments/" + id, t, "{\"amount\":\"2500\"}").andExpect(status().isOk()));
        assertThat(changed.get("warning").asText()).contains("more than");

        // Not to a future date, not a bad budget, and a payment can't turn into a move
        patchJson("/api/payments/" + id, t, "{\"occurredOn\":\"%s\"}".formatted(today.plusDays(3))).andExpect(status().isBadRequest());
        patchJson("/api/payments/" + id, t, "{\"category\":\"PIZZA\"}").andExpect(status().isBadRequest());
        patchJson("/api/payments/" + id, t, "{\"transferToAccountId\":\"%s\"}".formatted(bank)).andExpect(status().isBadRequest());

        // Another family can't see or change it
        String other = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Other","username":"oth%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        mvc.perform(get("/api/payments/" + id).header("Authorization", other)).andExpect(status().isNotFound());
        patchJson("/api/payments/" + id, other, "{\"category\":\"HOME\"}").andExpect(status().isNotFound());
    }

    @Test
    void a_move_changes_its_boxes_and_a_statement_line_only_its_budget() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Khalid","username":"mov%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"ENBD","balance":"10000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();
        String savings = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Savings","balance":"0","asOf":"%s","savings":true}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();
        String cash = read(postJson("/api/accounts", t, """
                {"kind":"CASH","balance":"0","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();

        // Cash out of the bank, but it really went to savings
        String move = read(postJson("/api/payments", t, """
                {"amount":"500","paidFromAccountId":"%s","transferToAccountId":"%s"}""".formatted(bank, cash))
                .andExpect(status().isCreated())).get("id").asText();
        assertThat(read(mvc.perform(get("/api/payments/" + move).header("Authorization", t))).get("move").asBoolean()).isTrue();
        JsonNode m = read(patchJson("/api/payments/" + move, t, "{\"transferToAccountId\":\"%s\"}".formatted(savings))
                .andExpect(status().isOk()));
        assertThat(m.get("category").asText()).isEqualTo("TRANSFER");
        assertThat(m.get("description").asText()).isEqualTo("Moved to Savings");
        assertThat(balance(t, cash)).isZero();
        assertThat(balance(t, savings)).isEqualTo(50000);
        assertThat(balance(t, bank)).isEqualTo(1000000 - 50000);
        patchJson("/api/payments/" + move, t, "{\"transferToAccountId\":\"%s\"}".formatted(bank)).andExpect(status().isBadRequest());

        // A line read from a statement keeps the statement's amount and date; its budget can change
        String line = read(postJson("/api/payments", t, """
                {"amount":"80","description":"CAREEM","category":"EATING_OUT","paidFromAccountId":"%s"}""".formatted(bank))
                .andExpect(status().isCreated())).get("id").asText();
        jdbc.update("UPDATE ledger_transaction SET source = 'DOCUMENT' WHERE id = ?::uuid", line);
        JsonNode e = read(mvc.perform(get("/api/payments/" + line).header("Authorization", t)).andExpect(status().isOk()));
        assertThat(e.get("fullEdit").asBoolean()).isFalse();
        assertThat(e.get("canDelete").asBoolean()).isFalse();
        patchJson("/api/payments/" + line, t, "{\"amount\":\"90\"}").andExpect(status().isBadRequest());
        assertThat(read(patchJson("/api/payments/" + line, t, "{\"category\":\"TRANSPORT\"}").andExpect(status().isOk()))
                .get("category").asText()).isEqualTo("TRANSPORT");
    }

    @Test
    void a_kids_own_spending_is_theirs_to_change() throws Exception {
        String sara = "Bearer " + read(postJson("/api/auth/login", null,
                "{\"username\":\"sara\",\"password\":\"" + DemoFamily.PASSWORD + "\"}").andExpect(status().isOk()))
                .get("accessToken").asText();
        String kidRow = jdbc.queryForObject("""
                SELECT t.id::text FROM ledger_transaction t JOIN member m ON m.id = t.member_id
                WHERE m.role = 'CHILD' AND t.family_id = '00000000-0000-0000-0000-00000000f001' LIMIT 1
                """, String.class);
        mvc.perform(get("/api/payments/" + kidRow).header("Authorization", sara)).andExpect(status().isBadRequest());
        patchJson("/api/payments/" + kidRow, sara, "{\"category\":\"HOME\"}").andExpect(status().isBadRequest());
    }
}
