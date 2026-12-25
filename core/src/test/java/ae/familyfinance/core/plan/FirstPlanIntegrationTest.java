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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A real family's first plan: its monthly bills count even when this month's date has passed, and a rent cheque or
 * school term due before monthly saving can cover it is told plainly, not taken out of the month's split.
 */
@AutoConfigureMockMvc
class FirstPlanIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private JsonNode buckets(String token) throws Exception {
        return read(mvc.perform(get("/api/plan/buckets").header("Authorization", token)).andExpect(status().isOk()));
    }

    private long bucket(JsonNode b, String kind, String field) {
        for (JsonNode x : b.get("buckets")) {
            if (x.get("kind").asText().equals(kind)) {
                return x.get(field).get("minor").asLong();
            }
        }
        throw new AssertionError(kind);
    }

    @Test
    void bills_count_as_a_usual_month_and_an_early_cheque_is_told_not_taken() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"hudaf%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now();
        LocalDate nextMonth = today.withDayOfMonth(1).plusMonths(1);
        postJson("/api/plan/income", t, """
                {"name":"Pay","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(1))).andExpect(status().isCreated());
        // Monthly bills whose next date is next month, a rent cheque and a school term only days away
        postJson("/api/plan/commitments", t, """
                {"name":"DEWA","kind":"UTILITY","amount":"700","frequency":"MONTHLY","nextDueOn":"%s"}""".formatted(nextMonth))
                .andExpect(status().isCreated());
        postJson("/api/plan/commitments", t, """
                {"name":"Rent","kind":"RENT","amount":"15000","frequency":"QUARTERLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(3))).andExpect(status().isCreated());
        postJson("/api/plan/commitments", t, """
                {"name":"School fees","kind":"SCHOOL_FEES","amount":"10000","frequency":"TERMLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(3))).andExpect(status().isCreated());
        postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"}]}""").andExpect(status().isNoContent());

        JsonNode b = buckets(t);
        // DEWA 700 + rent 60,000 / 12 + school 30,000 / 12 = 700 + 5,000 + 2,500
        assertThat(bucket(b, "COMMITMENTS", "needed")).isEqualTo(820_000);
        assertThat(bucket(b, "EVERYDAY", "amount")).isGreaterThanOrEqualTo(250_000);
        assertThat(b.get("survivalCovered").asBoolean()).isTrue();
        String warnings = b.get("warnings").toString();
        assertThat(warnings).contains("Rent (AED 15,000) is due on").contains("School fees (AED 10,000) is due on")
                .contains("has to come from money you already have");
    }

    @Test
    void the_demo_family_keeps_this_months_numbers() throws Exception {
        String omar = "Bearer " + read(postJson("/api/auth/login", null, "{\"username\":\"omar\",\"password\":\"demo1234\"}")
                .andExpect(status().isOk())).get("accessToken").asText();
        JsonNode b = buckets(omar);
        JsonNode cf = read(mvc.perform(get("/api/plan/cashflow").header("Authorization", omar)).andExpect(status().isOk()));
        assertThat(bucket(b, "COMMITMENTS", "needed")).isEqualTo(cf.at("/commitments/total/minor").asLong());
        assertThat(b.get("warnings").toString()).doesNotContain("money you already have");
    }
}
