package ae.familyfinance.core.statement;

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
 * The money statement lists what came in, what went out and moves between boxes. Moves never count as spending, one box
 * shows its running balance, and typing a balance again shows the gap the payments don't explain.
 */
@AutoConfigureMockMvc
class StatementIntegrationTest extends PostgresIntegrationTest {

    static final String ENBD = "00000000-0000-0000-0000-0000000000e1";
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

    private JsonNode statement(String token, String query) throws Exception {
        return read(mvc.perform(get("/api/statement" + query).header("Authorization", token)).andExpect(status().isOk()));
    }

    private JsonNode line(JsonNode statement, String paymentId) {
        for (JsonNode l : statement.get("lines")) {
            if (paymentId.equals(l.path("paymentId").asText(null))) {
                return l;
            }
        }
        throw new AssertionError("no line for " + paymentId);
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        return mvc.perform(post(url).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void parents_only_and_months_in_range() throws Exception {
        mvc.perform(get("/api/statement").header("Authorization", login("layla"))).andExpect(status().isForbidden());
        String sara = login("sara");
        JsonNode s = statement(sara, "");
        assertThat(s.get("running").asBoolean()).isTrue();
        assertThat(s.get("next").isNull()).isTrue();
        assertThat(s.get("boxes").size()).isGreaterThan(2);
        assertThat(s.get("count").asInt()).isEqualTo(s.get("lines").size());
        mvc.perform(get("/api/statement?month=2001-01").header("Authorization", sara)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/statement?account=00000000-0000-0000-0000-000000000999").header("Authorization", sara))
                .andExpect(status().isNotFound());
        statement(sara, "?month=" + s.get("previous").asText());
    }

    @Test
    void payments_moves_and_a_retyped_balance() throws Exception {
        String sara = login("sara");
        List<String> made = new ArrayList<>();
        try {
            JsonNode before = statement(sara, "");
            long out0 = before.get("moneyOut").get("minor").asLong();
            long in0 = before.get("moneyIn").get("minor").asLong();

            String paid = read(postJson("/api/payments", sara, """
                    {"amount":"50","description":"Statement test groceries","category":"GROCERIES","paidFromAccountId":"%s"}"""
                    .formatted(CASH)).andExpect(status().isCreated())).get("id").asText();
            made.add(paid);
            String moved = read(postJson("/api/payments", sara, """
                    {"amount":"500","paidFromAccountId":"%s","transferToAccountId":"%s"}""".formatted(ENBD, CASH))
                    .andExpect(status().isCreated())).get("id").asText();
            made.add(moved);

            // All boxes: the payment is spending, the move is listed but counts as neither in nor out
            JsonNode all = statement(sara, "");
            assertThat(all.get("moneyOut").get("minor").asLong()).isEqualTo(out0 + 5000);
            assertThat(all.get("moneyIn").get("minor").asLong()).isEqualTo(in0);
            assertThat(all.get("movedIn").isNull()).isTrue();
            assertThat(line(all, paid).get("flow").asText()).isEqualTo("OUT");
            assertThat(line(all, paid).get("detail").asText()).isEqualTo("Groceries");
            JsonNode move = line(all, moved);
            assertThat(move.get("flow").asText()).isEqualTo("MOVE");
            assertThat(move.get("box").asText()).contains("ENBD");
            assertThat(move.get("toBox").asText()).isEqualTo("Cash at home");
            // Newest first
            assertThat(all.get("lines").get(0).get("paymentId").asText()).isEqualTo(moved);

            // The cash box: the move came in, the groceries went out, and the newest line's balance is the box's now
            JsonNode cash = statement(sara, "?account=" + CASH);
            assertThat(cash.get("accountKind").asText()).isEqualTo("CASH");
            assertThat(cash.get("movedIn").get("minor").asLong()).isGreaterThanOrEqualTo(50000);
            assertThat(line(cash, moved).get("intoBox").asBoolean()).isTrue();
            assertThat(line(cash, paid).get("intoBox").asBoolean()).isFalse();
            long now = cash.get("balanceNow").get("minor").asLong();
            assertThat(line(cash, moved).get("balanceAfter").get("minor").asLong()).isEqualTo(now);
            assertThat(line(cash, paid).get("balanceAfter").get("minor").asLong()).isEqualTo(now - 50000);
            JsonNode enbd = statement(sara, "?account=" + ENBD);
            assertThat(line(enbd, moved).get("intoBox").asBoolean()).isFalse();
            assertThat(enbd.get("movedOut").get("minor").asLong()).isGreaterThanOrEqualTo(50000);

            // Typing the cash again AED 100 lower: the gap shows, unexplained by any payment
            long typed = now - 10000;
            postJson("/api/accounts/" + CASH + "/balance", sara,
                    "{\"balance\":\"" + (typed / 100) + "\"}").andExpect(status().isOk());
            JsonNode after = statement(sara, "?account=" + CASH);
            JsonNode check = after.get("lines").get(0);
            assertThat(check.get("flow").asText()).isEqualTo("BALANCE");
            assertThat(check.get("amount").get("minor").asLong()).isEqualTo(typed);
            assertThat(check.get("gap").get("minor").asLong()).isEqualTo(-10000);
            assertThat(check.get("balanceAfter").get("minor").asLong()).isEqualTo(typed);
            assertThat(check.get("note").asText()).contains("without a payment saved");
            assertThat(after.get("unexplained").get("minor").asLong()).isLessThanOrEqualTo(-10000);
            // The payments before it are now inside the typed balance
            assertThat(line(after, moved).get("balanceAfter").isNull()).isTrue();
            assertThat(line(after, moved).get("note").asText()).isEqualTo("Already in the balance you typed");
            assertThat(statement(sara, "").get("unexplained").get("minor").asLong()).isLessThanOrEqualTo(-10000);
        } finally {
            for (String id : made) {
                jdbc.update("DELETE FROM ledger_transaction WHERE id = ?::uuid", id);
            }
            jdbc.update("DELETE FROM balance_check WHERE account_id = ?::uuid", CASH);
            jdbc.update("UPDATE money_account SET balance_minor = 65000 WHERE id = ?::uuid", CASH);
        }
    }
}
