package ae.familyfinance.core.plan;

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
 * The money cycle from salary to salary (khaled, 26 Dec 2026): the balance was typed before the salary landed. "Yes,
 * it's in" with an account adds the salary to that running balance; a bill marked paid isn't taken off again.
 */
@AutoConfigureMockMvc
class PayCycleIntegrationTest extends PostgresIntegrationTest {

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

    private JsonNode cashflow(String t) throws Exception {
        return read(mvc.perform(get("/api/plan/cashflow").header("Authorization", t)).andExpect(status().isOk()));
    }

    @Test
    void the_salary_goes_into_the_account_and_bills_already_paid_stay_paid() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Khalid","username":"cyc%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String salary = read(postJson("/api/plan/income", t, """
                {"name":"Salary","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today)).andExpect(status().isCreated())).get("id").asText();
        String rent = read(postJson("/api/plan/commitments", t, """
                {"name":"Rent","kind":"RENT","amount":"9000","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(6))).andExpect(status().isCreated())).get("id").asText();
        String du = read(postJson("/api/plan/commitments", t, """
                {"name":"du","kind":"TELECOM","amount":"400","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today)).andExpect(status().isCreated())).get("id").asText();
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Current","balance":"100","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated())).get("id").asText();

        // Salary on its way: free now is only the AED 100 there; du is due today and counts
        JsonNode cf = cashflow(t);
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000);
        assertThat(cf.at("/untilNextIncome/dues").toString()).contains("du", "Due today", "Rent");

        // "Yes, it's in" without an account, while the balance is still the old AED 100: Today asks for today's balance
        postJson("/api/plan/income/" + salary + "/arrived", t, "{\"on\":\"%s\"}".formatted(today)).andExpect(status().isOk());
        cf = cashflow(t);
        assertThat(cf.at("/untilNextIncome/typedBeforePay").asText()).isEqualTo("Salary");
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000 - 40_000 - 900_000);

        // Picking the account it landed in adds it there, like a cash book
        cf = read(postJson("/api/plan/income/" + salary + "/arrived", t, "{\"on\":\"%s\",\"accountId\":\"%s\"}"
                .formatted(today, bank)).andExpect(status().isOk()));
        assertThat(cf.at("/untilNextIncome/typedBeforePay").isNull()).isTrue();
        assertThat(cf.at("/untilNextIncome/payPending").size()).isZero();
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000 + 2_000_000 - 40_000 - 900_000);
        JsonNode accounts = read(mvc.perform(get("/api/accounts").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(accounts.toString()).contains("2010000");

        // du paid from the account today: off the balance once, and no longer due
        cf = read(postJson("/api/plan/commitments/" + du + "/paid", t, "{\"dueOn\":\"%s\",\"accountId\":\"%s\"}"
                .formatted(today, bank)).andExpect(status().isOk()));
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000 + 2_000_000 - 40_000 - 900_000);
        assertThat(cf.at("/untilNextIncome/dues").toString()).doesNotContain("Due today");

        // Rent already paid early from last month's pay, balance already shows it gone: no longer taken off
        cf = read(postJson("/api/plan/commitments/" + rent + "/paid", t, "{\"dueOn\":\"%s\"}".formatted(today.plusDays(6)))
                .andExpect(status().isOk()));
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000 + 2_000_000 - 40_000);
        // Undo puts it back
        cf = read(mvc.perform(delete("/api/plan/commitments/" + rent + "/paid").param("dueOn", today.plusDays(6).toString())
                .header("Authorization", t)).andExpect(status().isOk()));
        assertThat(cf.at("/untilNextIncome/free/minor").asLong()).isEqualTo(10_000 + 2_000_000 - 40_000 - 900_000);

        // A day the bill isn't due can't be marked
        postJson("/api/plan/commitments/" + rent + "/paid", t, "{\"dueOn\":\"%s\"}".formatted(today.plusDays(2)))
                .andExpect(status().isBadRequest());
    }
}
