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
 * A new family whose rent cheque and school term are only weeks away has saved nothing for them yet. Its emergency
 * buffer is sized on a usual month (rent and fees spread over the year), not on that first month's catch-up.
 */
@AutoConfigureMockMvc
class BufferIntegrationTest extends PostgresIntegrationTest {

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
    void the_buffer_leaves_out_the_first_months_catch_up_for_rent_and_school_fees() throws Exception {
        String huda = "Bearer " + read(postJson("/api/auth/signup", null, """
                {"displayName":"Huda","username":"hudab%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated())).get("accessToken").asText();
        LocalDate soon = LocalDate.now().plusDays(10);
        postJson("/api/plan/income", huda, """
                {"name":"Pay","kind":"FIXED","amount":"31000","frequency":"MONTHLY","nextOn":"%s"}"""
                .formatted(LocalDate.now().plusDays(5))).andExpect(status().isCreated());
        postJson("/api/plan/commitments", huda, """
                {"name":"Rent","kind":"RENT","amount":"24000","frequency":"QUARTERLY","nextDueOn":"%s"}""".formatted(soon))
                .andExpect(status().isCreated());
        postJson("/api/plan/commitments", huda, """
                {"name":"School fees","kind":"SCHOOL_FEES","amount":"14000","frequency":"TERMLY","nextDueOn":"%s"}""".formatted(soon))
                .andExpect(status().isCreated());
        postJson("/api/setup/budgets", huda, """
                {"lines":[{"category":"GROCERIES","amount":"2000"}]}""").andExpect(status().isNoContent());

        JsonNode buffer = read(mvc.perform(get("/api/setup/buffer").header("Authorization", huda)).andExpect(status().isOk()));
        // A usual month: rent 96,000 / 12 = 8,000, fees 42,000 / 12 = 3,500, groceries 2,000 = 13,500; × 3 = 40,500
        assertThat(buffer.at("/target/minor").asLong()).isEqualTo(4_100_000);
        assertThat(buffer.get("reason").asText()).contains("AED 13,500 a month");
    }
}
