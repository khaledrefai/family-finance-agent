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

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Each bank account and cash box keeps a running balance, like a cash book: payments from it take money off, money
 * moved into it adds, and a move between the family's own boxes is never spending.
 */
@AutoConfigureMockMvc
class MoneyBoxesIntegrationTest extends PostgresIntegrationTest {

    static final String ENBD = "00000000-0000-0000-0000-0000000000e1";
    static final String VISA = "00000000-0000-0000-0000-0000000000e3";
    static final String CASH = "00000000-0000-0000-0000-0000000000e5";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private String login(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + DemoFamily.PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(body).get("accessToken").asText();
    }

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        return mvc.perform(post(url).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode account(String token, String id) throws Exception {
        for (JsonNode a : read(mvc.perform(get("/api/accounts").header("Authorization", token)).andExpect(status().isOk()))) {
            if (a.get("id").asText().equals(id)) {
                return a;
            }
        }
        throw new AssertionError("no account " + id);
    }

    private long balance(String token, String id) throws Exception {
        return account(token, id).get("balance").get("minor").asLong();
    }

    private long freeUntilPay(String token) throws Exception {
        return read(mvc.perform(get("/api/plan/cashflow").header("Authorization", token)).andExpect(status().isOk()))
                .get("untilNextIncome").get("free").get("minor").asLong();
    }

    private long groceriesSpent(String token) throws Exception {
        return jdbc.queryForObject("""
                SELECT COALESCE(sum(amount_minor), 0) FROM ledger_transaction
                WHERE family_id = '00000000-0000-0000-0000-00000000f001' AND category = 'GROCERIES'
                  AND transfer_to_account_id IS NULL
                """, Long.class);
    }

    @Test
    void the_seeded_boxes_show_what_was_typed() throws Exception {
        String sara = login("sara");
        JsonNode enbd = account(sara, ENBD);
        // The seeded payments were in before the balances were typed, so the demo numbers are unchanged
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM ledger_transaction WHERE source = 'SEED' AND paid_from_account_id = ?::uuid
                  AND created_at > (SELECT balance_typed_at FROM money_account WHERE id = ?::uuid)
                """, Integer.class, ENBD, ENBD)).isZero();
        assertThat(enbd.get("typed")).isNotNull();
        assertThat(enbd.get("sinceTyped")).isNotNull();
        assertThat(account(sara, VISA).get("sinceTyped").isNull()).isTrue();
    }

    @Test
    void paying_from_a_box_takes_it_off_and_moving_money_is_not_spending() throws Exception {
        String sara = login("sara");
        List<String> made = new ArrayList<>();
        try {
            long cash0 = balance(sara, CASH);
            long enbd0 = balance(sara, ENBD);
            long free0 = freeUntilPay(sara);
            long groceries0 = groceriesSpent(sara);

            // Groceries paid with cash: the cash box drops, and so does what is free until pay day
            JsonNode paid = read(postJson("/api/payments", sara, """
                    {"amount":"50","description":"Box test groceries","category":"GROCERIES","paidFromAccountId":"%s"}"""
                    .formatted(CASH)).andExpect(status().isCreated()));
            made.add(paid.get("id").asText());
            assertThat(paid.get("leftBefore").get("minor").asLong()).isEqualTo(cash0);
            assertThat(balance(sara, CASH)).isEqualTo(cash0 - 5000);
            assertThat(account(sara, CASH).get("sinceTyped").get("minor").asLong())
                    .isEqualTo(balance(sara, CASH) - account(sara, CASH).get("typed").get("minor").asLong());
            assertThat(freeUntilPay(sara)).isEqualTo(free0 - 5000);
            assertThat(groceriesSpent(sara)).isEqualTo(groceries0 + 5000);

            // Cash taken out of the bank: ENBD drops, cash grows, nothing is spent and the free money is the same
            JsonNode moved = read(postJson("/api/payments", sara, """
                    {"amount":"500","paidFromAccountId":"%s","transferToAccountId":"%s"}""".formatted(ENBD, CASH))
                    .andExpect(status().isCreated()));
            made.add(moved.get("id").asText());
            assertThat(moved.get("category").asText()).isEqualTo("TRANSFER");
            assertThat(moved.get("description").asText()).isEqualTo("Moved to Cash at home");
            assertThat(balance(sara, ENBD)).isEqualTo(enbd0 - 50000);
            assertThat(balance(sara, CASH)).isEqualTo(cash0 - 5000 + 50000);
            assertThat(freeUntilPay(sara)).isEqualTo(free0 - 5000);
            assertThat(groceriesSpent(sara)).isEqualTo(groceries0 + 5000);

            // Not out of a card, and not into the same box
            postJson("/api/payments", sara, """
                    {"amount":"100","paidFromAccountId":"%s","transferToAccountId":"%s"}""".formatted(VISA, CASH))
                    .andExpect(status().isBadRequest());
            postJson("/api/payments", sara, """
                    {"amount":"100","paidFromAccountId":"%s","transferToAccountId":"%s"}""".formatted(CASH, CASH))
                    .andExpect(status().isBadRequest());

            // Typing the cash again starts its count over from what was typed
            postJson("/api/accounts/" + CASH + "/balance", sara, "{\"balance\":\"300\"}").andExpect(status().isOk());
            JsonNode cash = account(sara, CASH);
            assertThat(cash.get("balance").get("minor").asLong()).isEqualTo(30000);
            assertThat(cash.get("sinceTyped").get("minor").asLong()).isZero();
        } finally {
            for (String id : made) {
                jdbc.update("DELETE FROM ledger_transaction WHERE id = ?::uuid", id);
            }
            jdbc.update("UPDATE money_account SET balance_minor = 65000 WHERE id = ?::uuid", CASH);
        }
    }

    @Test
    void a_family_with_no_cash_box_gets_one_to_move_money_into() throws Exception {
        String sara = login("sara");
        // The demo family has one: it is returned, not made again
        JsonNode cash = read(postJson("/api/accounts/cash", sara, "").andExpect(status().isOk()));
        assertThat(cash.get("id").asText()).isEqualTo(CASH);
        jdbc.update("UPDATE money_account SET status = 'ARCHIVED' WHERE id = ?::uuid", CASH);
        String made = null;
        try {
            JsonNode fresh = read(postJson("/api/accounts/cash", sara, "").andExpect(status().isOk()));
            made = fresh.get("id").asText();
            assertThat(made).isNotEqualTo(CASH);
            assertThat(fresh.get("kind").asText()).isEqualTo("CASH");
            assertThat(fresh.get("balance").get("minor").asLong()).isZero();
            assertThat(read(postJson("/api/accounts/cash", sara, "")).get("id").asText()).isEqualTo(made);
            mvc.perform(post("/api/accounts/cash").header("Authorization", login("layla"))).andExpect(status().isForbidden());
        } finally {
            if (made != null) {
                jdbc.update("DELETE FROM money_account WHERE id = ?::uuid", made);
            }
            jdbc.update("UPDATE money_account SET status = 'ACTIVE' WHERE id = ?::uuid", CASH);
        }
    }
}
