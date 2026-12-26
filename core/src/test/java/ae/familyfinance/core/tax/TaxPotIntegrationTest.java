package ae.familyfinance.core.tax;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A parent with freelance pay keeps 20% aside for tax. The plan uses the other 80%, the pot counts each pay day since
 * it was switched on, the part in the current account isn't free to spend, and tax paid comes out of the pot.
 */
@AutoConfigureMockMvc
class TaxPotIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        String body = r.andReturn().getResponse().getContentAsString();
        return body.isEmpty() ? null : json.readTree(body);
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String token,
                               String body) throws Exception {
        req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private JsonNode getJson(String url, String token) throws Exception {
        return read(mvc.perform(get(url).header("Authorization", token)).andExpect(status().isOk()));
    }

    private String login(String user) throws Exception {
        return "Bearer " + read(send(post("/api/auth/login"), null, "{\"username\":\"%s\",\"password\":\"demo1234\"}".formatted(user))
                .andExpect(status().isOk())).get("accessToken").asText();
    }

    @Test
    void freelance_pay_keeps_a_share_for_tax_until_it_is_paid() throws Exception {
        String t = "Bearer " + read(send(post("/api/auth/signup"), null, """
                {"displayName":"Rana","username":"ranat%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Dubai"));
        String work = read(send(post("/api/plan/income"), t, """
                {"name":"Design work","kind":"FIXED","amount":"10000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(today.plusDays(5))).andExpect(status().isCreated())).get("id").asText();
        send(post("/api/accounts"), t, """
                {"kind":"BANK","label":"Current","balance":"6000","asOf":"%s"}""".formatted(today))
                .andExpect(status().isCreated());

        // Before: no pot, the plan uses all the pay, and the UAE wording says most families don't need one
        JsonNode before = getJson("/api/tax", t);
        assertThat(before.get("active").asBoolean()).isFalse();
        assertThat(before.at("/country/code").asText()).isEqualTo("AE");
        assertThat(before.at("/country/noPersonalTax").asBoolean()).isTrue();
        assertThat(before.at("/country/sources").size()).isPositive();
        assertThat(getJson("/api/plan/cashflow", t).at("/income/total/minor").asLong()).isEqualTo(1_000_000);

        // 20% from 40 days ago: one pay day has come since (5 days from now, less a month)
        JsonNode on = read(send(put("/api/tax/income/" + work), t, """
                {"pct":20,"since":"%s"}""".formatted(today.minusDays(40))).andExpect(status().isOk()));
        assertThat(on.get("active").asBoolean()).isTrue();
        assertThat(on.at("/kept/minor").asLong()).isEqualTo(200_000);
        assertThat(on.at("/monthly/minor").asLong()).isEqualTo(200_000);
        assertThat(on.at("/heldInAccounts/minor").asLong()).isEqualTo(200_000);
        assertThat(on.get("nextDue").asText()).isNotBlank();
        assertThat(on.at("/incomes/0/pct").asInt()).isEqualTo(20);

        // The plan now uses AED 8,000, and the pot in the current account isn't free until pay day
        JsonNode cf = getJson("/api/plan/cashflow", t);
        assertThat(cf.at("/income/total/minor").asLong()).isEqualTo(800_000);
        boolean potLine = false;
        for (JsonNode l : cf.at("/untilNextIncome/why")) {
            if (l.get("label").asText().equals("Kept in the tax pot")) {
                potLine = true;
                assertThat(l.at("/amount/minor").asLong()).isEqualTo(-200_000);
            }
        }
        assertThat(potLine).isTrue();

        // Kept in a savings account instead: nothing is taken off the current account
        JsonNode apart = read(send(put("/api/tax/settings"), t, "{\"keptApart\":true}").andExpect(status().isOk()));
        assertThat(apart.get("keptApart").asBoolean()).isTrue();
        for (JsonNode l : getJson("/api/plan/cashflow", t).at("/untilNextIncome/why")) {
            assertThat(l.get("label").asText()).isNotEqualTo("Kept in the tax pot");
        }

        // Tax paid comes out of the pot, and an Undo puts it back
        JsonNode paid = read(send(post("/api/tax/payments"), t, """
                {"amount":"500","paidOn":"%s","note":"First instalment"}""".formatted(today)).andExpect(status().isOk()));
        assertThat(paid.at("/left/minor").asLong()).isEqualTo(150_000);
        assertThat(paid.at("/payments/0/note").asText()).isEqualTo("First instalment");
        JsonNode undone = read(send(delete("/api/tax/payments/" + paid.at("/payments/0/id").asText()), t, "")
                .andExpect(status().isOk()));
        assertThat(undone.at("/left/minor").asLong()).isEqualTo(200_000);

        // An own due date wins over the country's
        JsonNode own = read(send(put("/api/tax/settings"), t, """
                {"keptApart":true,"ownDueOn":"%s"}""".formatted(today.plusDays(60))).andExpect(status().isOk()));
        assertThat(own.get("nextDue").asText()).isEqualTo(today.plusDays(60).toString());
        assertThat(own.get("daysToDue").asLong()).isEqualTo(60);

        // Off again: the plan uses all the pay
        JsonNode off = read(send(put("/api/tax/income/" + work), t, "{\"pct\":null}").andExpect(status().isOk()));
        assertThat(off.get("active").asBoolean()).isFalse();
        assertThat(getJson("/api/plan/cashflow", t).at("/income/total/minor").asLong()).isEqualTo(1_000_000);
    }

    @Test
    void shares_are_checked_and_only_parents_can_use_the_pot() throws Exception {
        String omar = login("omar");
        JsonNode view = getJson("/api/tax", omar);
        assertThat(view.get("active").asBoolean()).isFalse(); // the demo family is unchanged
        String income = view.at("/incomes/0/id").asText();
        send(put("/api/tax/income/" + income), omar, "{\"pct\":75}").andExpect(status().isBadRequest());
        send(put("/api/tax/income/" + income), omar, "{\"pct\":10,\"since\":\"%s\"}"
                .formatted(LocalDate.now(ZoneId.of("Asia/Dubai")).plusDays(3))).andExpect(status().isBadRequest());
        send(post("/api/tax/payments"), omar, "{\"amount\":\"100\",\"paidOn\":\"%s\"}"
                .formatted(LocalDate.now(ZoneId.of("Asia/Dubai")).plusDays(1))).andExpect(status().isBadRequest());
        send(put("/api/tax/income/" + UUID.randomUUID()), omar, "{\"pct\":10}").andExpect(status().isNotFound());
        mvc.perform(get("/api/tax").header("Authorization", login("layla"))).andExpect(status().isForbidden());
    }
}
