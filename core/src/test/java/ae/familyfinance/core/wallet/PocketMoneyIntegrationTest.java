package ae.familyfinance.core.wallet;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * khaled 2026-12-27: "I want to give pocket money to my daughter, and give charity, but I don't know where in the
 * app". Pocket money leaves the parent's account and lands in the child's wallet, once; charity is its own kind of
 * payment.
 */
@AutoConfigureMockMvc
class PocketMoneyIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
                               String token, String body) throws Exception {
        req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private long balance(String token, String id) throws Exception {
        for (JsonNode a : read(mvc.perform(get("/api/accounts").header("Authorization", token)).andExpect(status().isOk()))) {
            if (a.get("id").asText().equals(id)) {
                return a.get("balance").get("minor").asLong();
            }
        }
        throw new AssertionError("no account " + id);
    }

    private long wallet(String token, UUID child) throws Exception {
        return read(mvc.perform(get("/api/wallet?memberId=" + child).header("Authorization", token)).andExpect(status().isOk()))
                .get("balance").get("minor").asLong();
    }

    @Test
    void pocket_money_leaves_the_account_once_lands_in_the_wallet_and_undo_takes_back_both() throws Exception {
        JsonNode signup = read(send(post("/api/auth/signup"), null, """
                {"displayName":"Khalid","username":"pm%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated()));
        String t = "Bearer " + signup.get("accessToken").asText();
        UUID family = jdbc.queryForObject("SELECT family_id FROM member WHERE username = ?", UUID.class, "pm" + tag);
        UUID mariam = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO member (id, family_id, display_name, role, age_band, username, password_hash)
                VALUES (?, ?, 'Mariam', 'CHILD', 'PRETEEN_10_12', ?, 'x')
                """, mariam, family, "pmk" + tag);
        jdbc.update("""
                INSERT INTO budget (family_id, member_id, category, period, limit_minor, bucket)
                VALUES (?, ?, 'POCKET_MONEY', 'WEEKLY', 5000, 'EVERYDAY')
                """, family, mariam);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String bank = read(send(post("/api/accounts"), t, """
                {"kind":"BANK","label":"ENBD","balance":"10000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();

        JsonNode kids = read(mvc.perform(get("/api/pocket-money").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(kids).hasSize(1);
        assertThat(kids.get(0).get("name").asText()).isEqualTo("Mariam");
        assertThat(kids.get(0).get("weekly").get("minor").asLong()).isEqualTo(5000);
        assertThat(kids.get(0).get("balance").get("minor").asLong()).isZero();

        // No child named: refused
        send(post("/api/payments"), t, """
                {"amount":"50","category":"POCKET_MONEY","paidFromAccountId":"%s"}""".formatted(bank))
                .andExpect(status().isBadRequest());

        JsonNode given = read(send(post("/api/payments"), t, """
                {"amount":"50","category":"POCKET_MONEY","paidFromAccountId":"%s","forMemberId":"%s"}"""
                .formatted(bank, mariam)).andExpect(status().isCreated()));
        assertThat(given.get("description").asText()).isEqualTo("Pocket money for Mariam");
        assertThat(balance(t, bank)).isEqualTo(1000000 - 5000);
        assertThat(wallet(t, mariam)).isEqualTo(5000);
        assertThat(jdbc.queryForObject("SELECT description FROM demo_wallet_entry WHERE ledger_transaction_id = ?::uuid",
                String.class, given.get("id").asText())).isEqualTo("Pocket money from Khalid");

        // The family's monthly budgets don't count it (a kid's later spending of it is their own)
        JsonNode budgets = read(mvc.perform(get("/api/budgets").header("Authorization", t)).andExpect(status().isOk()));
        for (JsonNode line : budgets.get("lines")) {
            assertThat(line.get("category").asText()).isNotEqualTo("POCKET_MONEY");
        }

        // A change of amount changes both
        send(patch("/api/payments/" + given.get("id").asText()), t, """
                {"amount":"60"}""").andExpect(status().isOk());
        assertThat(balance(t, bank)).isEqualTo(1000000 - 6000);
        assertThat(wallet(t, mariam)).isEqualTo(6000);
        // It can't be turned into another kind of payment, nor another payment into pocket money
        send(patch("/api/payments/" + given.get("id").asText()), t, """
                {"category":"SHOPPING"}""").andExpect(status().isBadRequest());

        // Undo takes back both
        mvc.perform(delete("/api/payments/" + given.get("id").asText()).header("Authorization", t)).andExpect(status().isNoContent());
        assertThat(balance(t, bank)).isEqualTo(1000000);
        assertThat(wallet(t, mariam)).isZero();
    }

    @Test
    void pocket_money_only_goes_to_a_kid_of_this_family_and_charity_is_its_own_kind() throws Exception {
        String t = "Bearer " + read(send(post("/api/auth/signup"), null, """
                {"displayName":"Huda","username":"ch%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String bank = read(send(post("/api/accounts"), t, """
                {"kind":"BANK","label":"ADCB","balance":"5000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();
        UUID me = jdbc.queryForObject("SELECT id FROM member WHERE username = ?", UUID.class, "ch" + tag);
        UUID layla = UUID.fromString("00000000-0000-0000-0000-0000000000c1"); // the demo family's child
        send(post("/api/payments"), t, """
                {"amount":"50","category":"POCKET_MONEY","paidFromAccountId":"%s","forMemberId":"%s"}"""
                .formatted(bank, layla)).andExpect(status().isBadRequest());
        send(post("/api/payments"), t, """
                {"amount":"50","category":"POCKET_MONEY","paidFromAccountId":"%s","forMemberId":"%s"}"""
                .formatted(bank, me)).andExpect(status().isBadRequest());

        JsonNode gift = read(send(post("/api/payments"), t, """
                {"amount":"200","description":"Charity: Red Crescent","category":"CHARITY","paidFromAccountId":"%s"}"""
                .formatted(bank)).andExpect(status().isCreated()));
        assertThat(gift.get("category").asText()).isEqualTo("CHARITY");
        assertThat(balance(t, bank)).isEqualTo(500000 - 20000);
        JsonNode edit = read(mvc.perform(get("/api/payments/" + gift.get("id").asText()).header("Authorization", t))
                .andExpect(status().isOk()));
        assertThat(edit.get("categoryLabel").asText()).isEqualTo("Charity");
        // A payment can't become pocket money after the fact: that goes through Give pocket money
        send(patch("/api/payments/" + gift.get("id").asText()), t, """
                {"category":"POCKET_MONEY"}""").andExpect(status().isBadRequest());
    }
}
