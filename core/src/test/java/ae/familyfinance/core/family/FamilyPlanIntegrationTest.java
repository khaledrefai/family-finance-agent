package ae.familyfinance.core.family;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** khaled asked 2026-12-26 for voice chat for Family Plus families. The app reads the plan from /api/me. */
@AutoConfigureMockMvc
class FamilyPlanIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private JsonNode me(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void a_new_family_is_free_until_the_owner_moves_it_to_family_plus() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String token = "Bearer " + json.readTree(mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"displayName":"Mona","username":"mona%s","password":"family-pass-1"}""".formatted(tag)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("accessToken").asText();

        JsonNode before = me(token);
        assertThat(before.get("plan").asText()).isEqualTo("FREE");

        // What ./deploy.sh plan does on the server
        jdbc.update("UPDATE family SET plan = 'PLUS' WHERE id = ?", UUID.fromString(before.get("familyId").asText()));
        assertThat(me(token).get("plan").asText()).isEqualTo("PLUS");
    }
}
