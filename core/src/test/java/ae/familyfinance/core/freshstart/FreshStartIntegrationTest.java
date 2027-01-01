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
                .andExpect(status().isOk());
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
        // The AED 500 counts in this month's budgets only if 3 days ago was this month (not on the 1st to 3rd)
        boolean paidThisMonth = today.minusDays(3).getMonth() == today.getMonth();
        assertThat(budgets.at("/spent/minor").asLong()).isEqualTo(paidThisMonth ? 50_000 : 0);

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

    @Test
    void on_pay_day_a_salary_not_in_the_balance_yet_still_counts_until_a_parent_says_it_is_in() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"hudap%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String salary = read(postJson("/api/plan/income", t, """
                {"name":"Salary","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today)).andExpect(status().isCreated())).get("id").asText();
        postJson("/api/plan/commitments", t, """
                {"name":"Rent","kind":"RENT","amount":"9000","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(6))).andExpect(status().isCreated());
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Current","balance":"2000","asOf":"%s"}""".formatted(today.minusDays(1)))
                .andExpect(status().isCreated())).get("id").asText();

        // The balance is from yesterday: today's salary isn't in it, and it pays the rent after pay day
        JsonNode cf = read(mvc.perform(get("/api/plan/cashflow").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(cf.at("/untilNextIncome/payPending/0/incomeId").asText()).isEqualTo(salary);
        assertThat(cf.at("/untilNextIncome/payPending/0/amount/minor").asLong()).isEqualTo(2_000_000);
        long pending = cf.at("/untilNextIncome/freeAfterPay/minor").asLong();
        assertThat(pending).isEqualTo(200_000 + 2_000_000 - 900_000);
        // What can be spent now is only what is really there
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(200_000);

        // "Can we afford it?" for AED 2,500: only the AED 2,000 there counts, and it says when the salary lands
        JsonNode a = read(postJson("/api/requests/assess", t, "{\"amount\":\"2500\"}").andExpect(status().isOk()));
        assertThat(a.get("verdict").asText()).isEqualTo("DOES_NOT_FIT");
        assertThat(a.at("/freeUntilPay/minor").asLong()).isEqualTo(200_000);
        assertThat(a.get("facts").toString()).contains("isn't in the account yet", "Once Salary is in");

        // Start over says the same, and adds the pay on its way
        String counts = "{\"accounts\":[{\"accountId\":\"%s\",\"balance\":\"2,000\"}]}".formatted(bank);
        JsonNode p = read(postJson("/api/fresh-start/preview", t, counts).andExpect(status().isOk()));
        assertThat(p.at("/payComingTotal/minor").asLong()).isEqualTo(2_000_000);
        assertThat(p.at("/left/minor").asLong()).isEqualTo(200_000 + 2_000_000 - 900_000);
        String countsIn = "{\"accounts\":[{\"accountId\":\"%s\",\"balance\":\"22,000\"}],\"payIn\":true}".formatted(bank);
        JsonNode in = read(postJson("/api/fresh-start/preview", t, countsIn).andExpect(status().isOk()));
        assertThat(in.at("/payComingTotal/minor").asLong()).isZero();
        assertThat(in.at("/left/minor").asLong()).isEqualTo(p.at("/left/minor").asLong());

        // "Yes, it's in": no longer added
        JsonNode after = read(postJson("/api/plan/income/" + salary + "/arrived", t, "{\"on\":\"%s\"}".formatted(today))
                .andExpect(status().isOk()));
        assertThat(after.at("/untilNextIncome/payPending").size()).isZero();
        assertThat(after.at("/untilNextIncome/free/minor").asLong()).isEqualTo(pending - 2_000_000);
        // A pay day still to come can't be marked
        postJson("/api/plan/income/" + salary + "/arrived", t, "{\"on\":\"%s\"}".formatted(today.plusDays(1)))
                .andExpect(status().isBadRequest());
    }
}
