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

/** Money paid outside the budgets (charity, shopping) is still in the month's total and has its own list. */
@AutoConfigureMockMvc
class AllOutIntegrationTest extends PostgresIntegrationTest {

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

    @Test
    void charity_and_shopping_count_in_everything_paid_out() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"huda%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Bank","balance":"5000"}""").andExpect(status().isCreated())).get("id").asText();
        postJson("/api/payments", t, """
                {"amount":"200","description":"Groceries","category":"GROCERIES","paidFromAccountId":"%s"}""".formatted(bank)).andExpect(status().is2xxSuccessful());
        postJson("/api/payments", t, """
                {"amount":"50","description":"Mosque donation","category":"CHARITY","paidFromAccountId":"%s"}""".formatted(bank)).andExpect(status().is2xxSuccessful());
        postJson("/api/payments", t, """
                {"amount":"120","description":"Shoes","category":"SHOPPING","paidFromAccountId":"%s"}""".formatted(bank)).andExpect(status().is2xxSuccessful());

        JsonNode all = read(mvc.perform(get("/api/budgets/all-out").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(all.get("total").get("minor").asLong()).isEqualTo(37000);
        JsonNode charity = null;
        for (JsonNode g : all.get("groups")) {
            if (g.get("category").asText().equals("CHARITY")) charity = g;
        }
        assertThat(charity).isNotNull();
        assertThat(charity.get("budget").asBoolean()).isFalse();
        assertThat(charity.get("spent").get("text").asText()).isEqualTo("AED 50");

        JsonNode list = read(mvc.perform(get("/api/budgets/CHARITY/spending").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(list.get("budget").asBoolean()).isFalse();
        assertThat(list.get("count").asInt()).isEqualTo(1);
        assertThat(list.get("spends").get(0).get("description").asText()).isEqualTo("Mosque donation");

        JsonNode overview = read(mvc.perform(get("/api/overview").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(overview.get("paidOut").get("minor").asLong()).isEqualTo(37000);

        mvc.perform(get("/api/budgets/HOTEL/spending").header("Authorization", t)).andExpect(status().isNotFound());
    }
}
