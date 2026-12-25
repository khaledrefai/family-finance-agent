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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * khaled added a loan under Plan, Income and bills, and the confirmed money buckets didn't move. Now a parent's
 * change to bills, income or budgets fits the confirmed split to the new numbers straight away.
 */
@AutoConfigureMockMvc
class BillChangesRefitBucketsIntegrationTest extends PostgresIntegrationTest {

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
    void a_new_loan_moves_the_confirmed_buckets_and_removing_it_frees_the_money() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"hudal%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now();
        postJson("/api/plan/income", t, """
                {"name":"Pay","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(1))).andExpect(status().isCreated());
        postJson("/api/plan/commitments", t, """
                {"name":"DEWA","kind":"UTILITY","amount":"700","frequency":"MONTHLY","nextDueOn":"%s"}""".formatted(today.plusDays(10)))
                .andExpect(status().isCreated());
        postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"}]}""").andExpect(status().isNoContent());
        postJson("/api/plan/buckets/confirm", t, "{}").andExpect(status().isOk());
        JsonNode before = buckets(t);
        assertThat(bucket(before, "COMMITMENTS", "amount")).isEqualTo(70_000);
        assertThat(bucket(before, "FUN", "amount")).isEqualTo(200_000);

        JsonNode loan = read(postJson("/api/plan/commitments", t, """
                {"name":"Car loan","kind":"LOAN","amount":"3000","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(30))).andExpect(status().isCreated()));

        JsonNode after = buckets(t);
        assertThat(after.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(bucket(after, "COMMITMENTS", "amount")).isEqualTo(370_000);
        assertThat(bucket(after, "COMMITMENTS", "shortBy")).isZero();
        // Fun gives way first (AED 2,000), then set aside for investing (AED 1,000); budgets and giving keep theirs
        assertThat(bucket(after, "FUN", "amount")).isZero();
        assertThat(bucket(after, "INVEST_ASIDE", "amount")).isEqualTo(bucket(before, "INVEST_ASIDE", "amount") - 100_000);
        assertThat(bucket(after, "EVERYDAY", "amount")).isEqualTo(250_000);
        assertThat(bucket(after, "GIVING", "amount")).isEqualTo(bucket(before, "GIVING", "amount"));
        assertThat(after.get("warnings").toString()).doesNotContain("Commitments");

        // The loan is paid off: Fun fills back to 10% of pay (AED 2,000), the other AED 1,000 is set aside (no goal yet)
        mvc.perform(delete("/api/plan/commitments/" + loan.get("id").asText()).header("Authorization", t))
                .andExpect(status().is2xxSuccessful());
        JsonNode paidOff = buckets(t);
        assertThat(bucket(paidOff, "COMMITMENTS", "amount")).isEqualTo(70_000);
        assertThat(bucket(paidOff, "FUN", "amount")).isEqualTo(200_000);
        assertThat(bucket(paidOff, "INVEST_ASIDE", "amount")).isEqualTo(bucket(before, "INVEST_ASIDE", "amount"));
    }

    @Test
    void bigger_budgets_raise_everyday_in_the_confirmed_split() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Noor","username":"noorb%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        postJson("/api/plan/income", t, """
                {"name":"Pay","kind":"FIXED","amount":"20000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(LocalDate.now().plusDays(1))).andExpect(status().isCreated());
        postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"}]}""").andExpect(status().isNoContent());
        postJson("/api/plan/buckets/confirm", t, "{}").andExpect(status().isOk());
        postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"3500"}]}""").andExpect(status().isNoContent());
        assertThat(bucket(buckets(t), "EVERYDAY", "amount")).isEqualTo(350_000);
    }
}
