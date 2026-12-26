package ae.familyfinance.core.family;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * khaled asked 2026-12-26 to change the family's country and currency. Saved amounts are converted once at the rate
 * the parent types, or kept as they are when the parent says they were already in the new currency.
 */
@AutoConfigureMockMvc
class PlaceIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
                               String token, String body) throws Exception {
        req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private String signUp(String extra) throws Exception {
        return "Bearer " + read(send(post("/api/auth/signup"), null, """
                {"displayName":"Sara","username":"sara%s","password":"family-pass-1"%s}""".formatted(tag, extra))
                .andExpect(status().isCreated())).get("accessToken").asText();
    }

    /** AED 10,000 pay, AED 6,000 rent, a groceries budget of AED 2,500 and a bank account with AED 1,000.50. */
    private String familyWithMoney() throws Exception {
        String t = signUp("");
        LocalDate today = LocalDate.now();
        send(post("/api/plan/income"), t, """
                {"name":"Pay","kind":"FIXED","amount":"10000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(1))).andExpect(status().isCreated());
        send(post("/api/plan/commitments"), t, """
                {"name":"Rent","kind":"RENT","amount":"6000","frequency":"MONTHLY","nextDueOn":"%s"}"""
                .formatted(today.plusDays(5))).andExpect(status().isCreated());
        send(post("/api/setup/budgets"), t, """
                {"lines":[{"category":"GROCERIES","amount":"2500"}]}""").andExpect(status().isOk());
        send(post("/api/accounts"), t, """
                {"kind":"BANK","label":"Current","balance":"1000.50","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated());
        return t;
    }

    private JsonNode me(String t) throws Exception {
        return read(mvc.perform(get("/api/me").header("Authorization", t)).andExpect(status().isOk()));
    }

    @Test
    void a_new_family_starts_in_the_uae_or_where_the_parent_picked() throws Exception {
        JsonNode uae = me(signUp(""));
        assertThat(uae.get("country").asText()).isEqualTo("AE");
        assertThat(uae.get("currency").asText()).isEqualTo("AED");
        assertThat(uae.get("uaeFeatures").asBoolean()).isTrue();

        String uk = "Bearer " + read(send(post("/api/auth/signup"), null, """
                {"displayName":"Tom","username":"tom%s","password":"family-pass-1","country":"GB"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        JsonNode m = me(uk);
        assertThat(m.get("currency").asText()).isEqualTo("GBP");
        assertThat(m.get("uaeFeatures").asBoolean()).isFalse();

        JsonNode place = read(mvc.perform(get("/api/family/place").header("Authorization", uk)).andExpect(status().isOk()));
        assertThat(place.get("countryName").asText()).isEqualTo("United Kingdom");
        assertThat(place.get("uaeOnly").size()).isGreaterThan(0);
        assertThat(place.get("hasAmounts").asBoolean()).isFalse();
    }

    @Test
    void with_nothing_saved_the_currency_just_changes() throws Exception {
        String t = signUp("");
        JsonNode v = read(send(put("/api/family/place"), t, """
                {"country":"SA"}""").andExpect(status().isOk()));
        assertThat(v.get("currency").asText()).isEqualTo("SAR");
        assertThat(v.at("/lastChange/how").asText()).isEqualTo("SAME_NUMBERS");
    }

    @Test
    void saved_amounts_need_the_parent_to_say_what_they_are() throws Exception {
        String t = familyWithMoney();
        JsonNode refused = read(send(put("/api/family/place"), t, """
                {"country":"GB","currency":"GBP"}""").andExpect(status().isBadRequest()));
        assertThat(refused.toString()).contains("in AED (convert them) or already in GBP");
        assertThat(me(t).get("currency").asText()).isEqualTo("AED");
    }

    @Test
    void converting_multiplies_every_saved_amount_once_at_the_typed_rate() throws Exception {
        String t = familyWithMoney();
        JsonNode preview = read(send(post("/api/family/place/preview"), t, """
                {"country":"GB","how":"CONVERTED","rate":"0.22"}""").andExpect(status().isOk()));
        assertThat(preview.at("/lines/0/what").asText()).isEqualTo("Take-home pay");
        assertThat(preview.at("/lines/0/after/text").asText()).isEqualTo("GBP 2,200");
        assertThat(me(t).get("currency").asText()).isEqualTo("AED"); // a preview changes nothing

        JsonNode v = read(send(put("/api/family/place"), t, """
                {"country":"GB","currency":"GBP","how":"CONVERTED","rate":"0.22"}""").andExpect(status().isOk()));
        assertThat(v.get("currency").asText()).isEqualTo("GBP");
        assertThat(v.at("/lastChange/rate").decimalValue()).isEqualByComparingTo("0.22");

        JsonNode incomes = read(mvc.perform(get("/api/plan/income").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(incomes.at("/0/amount/minor").asLong()).isEqualTo(220_000);
        assertThat(incomes.at("/0/amount/text").asText()).isEqualTo("GBP 2,200");

        JsonNode accounts = read(mvc.perform(get("/api/accounts").header("Authorization", t)).andExpect(status().isOk()));
        // AED 1,000.50 x 0.22 = GBP 220.11
        assertThat(accounts.toString()).contains("GBP 220.11");

        // The cash flow still adds up in one currency
        mvc.perform(get("/api/plan/cashflow").header("Authorization", t)).andExpect(status().isOk());
        JsonNode budgets = read(mvc.perform(get("/api/setup/budgets/current").header("Authorization", t))
                .andExpect(status().isOk()));
        assertThat(budgets.toString()).contains("GBP 550").doesNotContain("AED");
    }

    @Test
    void same_numbers_keeps_the_figures_and_changes_only_the_label() throws Exception {
        String t = familyWithMoney();
        send(put("/api/family/place"), t, """
                {"country":"US","how":"SAME_NUMBERS"}""").andExpect(status().isOk());
        JsonNode incomes = read(mvc.perform(get("/api/plan/income").header("Authorization", t)).andExpect(status().isOk()));
        assertThat(incomes.at("/0/amount/text").asText()).isEqualTo("USD 10,000");
    }

    @Test
    void uae_only_parts_say_so_outside_the_uae() throws Exception {
        String t = familyWithMoney();
        send(put("/api/family/place"), t, """
                {"country":"GB","how":"CONVERTED","rate":"0.22"}""").andExpect(status().isOk());
        JsonNode meals = read(mvc.perform(get("/api/meals").header("Authorization", t)).andExpect(status().isConflict()));
        assertThat(meals.toString()).contains("only works for families in the UAE");
        mvc.perform(get("/api/outings").header("Authorization", t)).andExpect(status().isConflict());
        mvc.perform(get("/api/outings/saved").header("Authorization", t)).andExpect(status().isOk());
        mvc.perform(get("/api/meals/saved").header("Authorization", t)).andExpect(status().isNoContent());
        // Wealth still works with no gold and no gold price in pounds
        mvc.perform(get("/api/wealth").header("Authorization", t)).andExpect(status().isOk());
        JsonNode gold = read(mvc.perform(get("/api/gold").header("Authorization", t)).andExpect(status().isConflict()));
        assertThat(gold.toString()).contains("Type today's price per gram in GBP");
    }

    @Test
    void a_country_change_alone_keeps_the_currency() throws Exception {
        String t = familyWithMoney();
        JsonNode v = read(send(put("/api/family/place"), t, """
                {"country":"QA","currency":"AED"}""").andExpect(status().isOk()));
        assertThat(v.get("country").asText()).isEqualTo("QA");
        assertThat(v.get("currency").asText()).isEqualTo("AED");
        assertThat(v.at("/lastChange/how").asText()).isEqualTo("NONE");
        assertThat(v.get("uaeFeatures").asBoolean()).isFalse();
    }

    @Test
    void the_demo_family_stays_in_the_uae() throws Exception {
        String omar = "Bearer " + read(send(post("/api/auth/login"), null, """
                {"username":"omar","password":"demo1234"}""").andExpect(status().isOk())).get("accessToken").asText();
        JsonNode r = read(send(put("/api/family/place"), omar, """
                {"country":"GB","how":"SAME_NUMBERS"}""").andExpect(status().isConflict()));
        assertThat(r.toString()).contains("demo family stays in the UAE");
    }

    @Test
    void rates_are_read_carefully() {
        assertThat(PlaceService.parseRate("0,22")).isEqualByComparingTo("0.22");
        assertThat(PlaceService.convertMinor(100_050, new BigDecimal("0.22"))).isEqualTo(22_011);
        assertThat(PlaceService.convertMinor(5, new BigDecimal("0.5"))).isEqualTo(3); // 2.5 rounds half up
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PlaceService.parseRate("-1"))
                .hasMessageContaining("more than zero");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> PlaceService.parseRate("abc"))
                .hasMessageContaining("couldn't read");
    }
}
