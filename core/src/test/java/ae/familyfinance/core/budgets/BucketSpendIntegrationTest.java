package ae.familyfinance.core.budgets;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Budgets page's one table: every bucket with planned, spent and left, and the budgets under Everyday. */
@AutoConfigureMockMvc
class BucketSpendIntegrationTest extends PostgresIntegrationTest {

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

    private static JsonNode bucket(JsonNode t, String kind) {
        for (JsonNode b : t.get("buckets")) {
            if (b.get("kind").asText().equals(kind)) return b;
        }
        throw new AssertionError("no bucket " + kind);
    }

    @Test
    void the_demo_family_sees_each_bucket_with_its_budgets() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/login", null, """
                {"username":"omar","password":"demo1234"}""").andExpect(status().isOk())).get("accessToken").asText();
        JsonNode table = read(mvc.perform(get("/api/budgets/by-bucket").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(table.get("buckets")).hasSize(6);
        JsonNode everyday = bucket(table, "EVERYDAY");
        assertThat(everyday.get("rows").size()).isGreaterThan(1);
        long sum = 0;
        for (JsonNode r : everyday.get("rows")) sum += r.get("spent").get("minor").asLong();
        assertThat(everyday.get("spent").get("minor").asLong()).isEqualTo(sum);
        assertThat(bucket(table, "GOALS").get("spent").isNull()).isTrue();
        long planned = 0;
        for (JsonNode b : table.get("buckets")) planned += b.get("planned").get("minor").asLong();
        assertThat(table.get("planned").get("minor").asLong()).isEqualTo(planned);
    }

    @Test
    void charity_goes_to_giving_and_spending_with_no_budget_to_fun() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"huda%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Bank","balance":"5000"}""").andExpect(status().isCreated())).get("id").asText();
        postJson("/api/payments", t, """
                {"amount":"50","description":"Mosque donation","category":"CHARITY","paidFromAccountId":"%s"}""".formatted(bank)).andExpect(status().is2xxSuccessful());
        postJson("/api/payments", t, """
                {"amount":"120","description":"Shoes","category":"SHOPPING","paidFromAccountId":"%s"}""".formatted(bank)).andExpect(status().is2xxSuccessful());

        JsonNode table = read(mvc.perform(get("/api/budgets/by-bucket").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(bucket(table, "GIVING").get("spent").get("text").asText()).isEqualTo("AED 50");
        JsonNode fun = bucket(table, "FUN");
        assertThat(fun.get("spent").get("text").asText()).isEqualTo("AED 120");
        assertThat(fun.get("rows").get(0).get("category").asText()).isEqualTo("SHOPPING");
        assertThat(table.get("spent").get("text").asText()).isEqualTo("AED 170");
    }

    @Test
    void a_child_cannot_see_it() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/login", null, """
                {"username":"layla","password":"demo1234"}""").andExpect(status().isOk())).get("accessToken").asText();
        mvc.perform(get("/api/budgets/by-bucket").header("Authorization", t)).andExpect(status().isForbidden());
    }
}
