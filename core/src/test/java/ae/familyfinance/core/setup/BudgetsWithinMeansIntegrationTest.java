package ae.familyfinance.core.setup;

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
 * khaled asked 2026-12-26 that budgets and spending can't be more than the family has. Budgets above income less
 * bills are refused (nothing saved); a payment above what the account or card has left is recorded with a warning.
 */
@AutoConfigureMockMvc
class BudgetsWithinMeansIntegrationTest extends PostgresIntegrationTest {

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

    /** A family on AED 10,000 a month with AED 6,000 of bills: AED 4,000 left for budgets. */
    private String family() throws Exception {
        String t = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"hudab%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now();
        postJson("/api/plan/income", t, """
                {"name":"Pay","kind":"FIXED","amount":"10000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(1))).andExpect(status().isCreated());
        postJson("/api/plan/commitments", t, """
                {"name":"Rent","kind":"RENT","amount":"6000","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(5))).andExpect(status().isCreated());
        return t;
    }

    @Test
    void budgets_more_than_income_less_bills_are_refused_and_nothing_changes() throws Exception {
        String t = family();
        JsonNode ok = read(postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"},{"category":"EATING_OUT","amount":"1000"}]}""")
                .andExpect(status().isOk()));
        assertThat(ok.get("fits").asBoolean()).isTrue();
        assertThat(ok.at("/room/minor").asLong()).isEqualTo(400_000);

        JsonNode refused = read(postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"},{"category":"EATING_OUT","amount":"2000"}]}""")
                .andExpect(status().isUnprocessableEntity()));
        assertThat(refused.toString()).contains("AED 500 more than the AED 4,000 left after the bills");

        JsonNode now = read(mvc.perform(get("/api/setup/budgets/current").header("Authorization", t)).andExpect(status().isOk()));
        for (JsonNode l : now.get("lines")) {
            if (l.get("category").asText().equals("EATING_OUT")) {
                assertThat(l.at("/amount/minor").asLong()).isEqualTo(100_000);
            }
        }
        assertThat(now.at("/room/minor").asLong()).isEqualTo(400_000);
    }

    @Test
    void groceries_alone_over_the_room_are_saved_with_a_warning() throws Exception {
        String t = family();
        JsonNode saved = read(postJson("/api/setup/budgets", t, """
                {"lines":[{"category":"GROCERIES","amount":"4500"}]}""").andExpect(status().isOk()));
        assertThat(saved.get("fits").asBoolean()).isFalse();
        assertThat(saved.get("blocked").asBoolean()).isFalse();
        assertThat(saved.get("message").asText()).startsWith("Saved, but");
    }

    @Test
    void a_payment_more_than_the_account_has_is_recorded_with_a_warning() throws Exception {
        String t = family();
        LocalDate today = LocalDate.now();
        String bank = read(postJson("/api/accounts", t, """
                {"kind":"BANK","label":"Current","balance":"1000","asOf":"%s"}""".formatted(today.minusDays(2)))
                .andExpect(status().isCreated())).get("id").asText();
        JsonNode first = read(postJson("/api/payments", t, """
                {"amount":"700","category":"GROCERIES","paidFromAccountId":"%s"}""".formatted(bank))
                .andExpect(status().isCreated()));
        assertThat(first.get("warning").isNull()).isTrue();
        assertThat(first.at("/leftBefore/minor").asLong()).isEqualTo(100_000);

        JsonNode second = read(postJson("/api/payments", t, """
                {"amount":"500","category":"GROCERIES","paidFromAccountId":"%s"}""".formatted(bank))
                .andExpect(status().isCreated()));
        assertThat(second.at("/leftBefore/minor").asLong()).isEqualTo(30_000);
        assertThat(second.get("warning").asText()).contains("AED 200 more than the AED 300").contains("It's recorded");

        String card = read(postJson("/api/accounts", t, """
                {"kind":"CREDIT_CARD","label":"Visa","balance":"900","asOf":"%s","limit":"1000","statementDay":20,"dueDay":15}"""
                .formatted(today)).andExpect(status().isCreated())).get("id").asText();
        JsonNode onCard = read(postJson("/api/payments", t, """
                {"amount":"250","category":"EATING_OUT","paidFromAccountId":"%s"}""".formatted(card))
                .andExpect(status().isCreated()));
        assertThat(onCard.get("warning").asText()).contains("of credit left on Visa");
    }
}
