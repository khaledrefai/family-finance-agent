package ae.familyfinance.core.freshstart;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Starting over: a family that lost track types what is in the bank now. The gap is saved as "Not sure where"
 * (no budget bar), the balance is today's, and the fresh plan until pay day counts the spending since.
 */
@AutoConfigureMockMvc
class FreshStartIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        String body = r.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? null : json.readTree(body);
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private String login(String user) throws Exception {
        return "Bearer " + read(postJson("/api/auth/login", null, "{\"username\":\"%s\",\"password\":\"demo1234\"}".formatted(user))
                .andExpect(status().isOk())).get("accessToken").asText();
    }

    @Test
    void a_family_that_lost_track_starts_over_until_pay_day() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Sara","username":"saraf%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        postJson("/api/plan/income", t, """
                {"name":"Salary","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(6))).andExpect(status().isCreated());
        postJson("/api/plan/commitments", t, """
                {"name":"du","kind":"UTILITY","amount":"400","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(2))).andExpect(status().isCreated());
        postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"3000"},{"category":"EATING_OUT","amount":"1200"}]}""")
                .andExpect(status().isNoContent());
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Current","balance":"8000","asOf":"%s"}""".formatted(today.minusDays(5)))
                .andExpect(status().isCreated())).get("id").asText();
        postJson("/api/payments", t, """
                {"amount":"500","category":"GROCERIES","paidFromAccountId":"%s","occurredOn":"%s"}"""
                .formatted(bank, today.minusDays(3))).andExpect(status().isCreated());

        String counts = "{\"accounts\":[{\"accountId\":\"%s\",\"balance\":\"5,000\"}]}".formatted(bank);
        JsonNode p = read(postJson("/api/fresh-start/preview", t, counts).andExpect(status().isOk()));
        assertThat(p.at("/accounts/0/expected/minor").asLong()).isEqualTo(750_000);
        assertThat(p.at("/unplaced/minor").asLong()).isEqualTo(250_000);
        assertThat(p.at("/mustPay/minor").asLong()).isEqualTo(40_000);
        assertThat(p.at("/left/minor").asLong()).isEqualTo(460_000);
        assertThat(p.get("days").asInt()).isEqualTo(6);
        assertThat(p.get("nextPayOn").asText()).isEqualTo(today.plusDays(6).toString());
        // A preview saves nothing
        assertThat(read(mvc.perform(get("/api/fresh-start").header("Authorization", t)).andExpect(status().isNoContent()))).isNull();

        JsonNode s = read(postJson("/api/fresh-start", t, counts).andExpect(status().isCreated()));
        assertThat(s.at("/progress/leftNow/minor").asLong()).isEqualTo(460_000);

        // Today's balance is saved; the gap is a payment with no budget bar
        JsonNode accounts = read(mvc.perform(get("/api/accounts").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(accounts.get(0).at("/balance/minor").asLong()).isEqualTo(500_000);
        JsonNode budgets = read(mvc.perform(get("/api/budgets").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(budgets.toString()).doesNotContain("UNPLACED");
        assertThat(budgets.at("/spent/minor").asLong()).isEqualTo(50_000);

        // Spending after the start counts against the fresh plan
        postJson("/api/payments", t, """
                {"amount":"100","category":"GROCERIES","paidFromAccountId":"%s"}""".formatted(bank))
                .andExpect(status().isCreated());
        JsonNode now = read(mvc.perform(get("/api/fresh-start").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(now.at("/spent/minor").asLong()).isEqualTo(10_000);
        assertThat(now.at("/leftNow/minor").asLong()).isEqualTo(450_000);

        // Starting over again the same day replaces the plan and finds no new gap
        JsonNode again = read(postJson("/api/fresh-start", t, counts).andExpect(status().isCreated()));
        assertThat(again.at("/plan/unplaced/minor").asLong()).isZero();

        mvc.perform(delete("/api/fresh-start").header("Authorization", t)).andExpect(status().isNoContent());
        mvc.perform(get("/api/fresh-start").header("Authorization", t)).andExpect(status().isNoContent());
    }

    @Test
    void only_a_parent_can_start_over_and_only_with_current_accounts() throws Exception {
        String omar = login("omar");
        JsonNode accounts = read(mvc.perform(get("/api/accounts").header("Authorization", omar)).andExpect(status().isOk()));
        String card = null;
        for (JsonNode a : accounts) {
            if (a.get("kind").asText().equals("CREDIT_CARD")) {
                card = a.get("id").asText();
            }
        }
        assertThat(card).isNotNull();
        postJson("/api/fresh-start/preview", omar, "{\"accounts\":[{\"accountId\":\"%s\",\"balance\":\"100\"}]}".formatted(card))
                .andExpect(status().isBadRequest());
        postJson("/api/fresh-start/preview", login("layla"), "{\"accounts\":[]}").andExpect(status().isForbidden());
    }
}
