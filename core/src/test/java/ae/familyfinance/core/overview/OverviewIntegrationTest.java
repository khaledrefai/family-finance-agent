package ae.familyfinance.core.overview;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The big picture on Today: the demo family's figures, and children can't see it. */
@AutoConfigureMockMvc
class OverviewIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private String login(String user) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"%s\",\"password\":\"demo1234\"}".formatted(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(body).get("accessToken").asText();
    }

    @Test
    void a_parent_sees_the_big_picture_and_a_child_does_not() throws Exception {
        String body = mvc.perform(get("/api/overview").header("Authorization", login("sara")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode o = json.readTree(body);
        assertThat(o.get("hasBalance").asBoolean()).isTrue();
        assertThat(o.get("have").get("minor").asLong()).isPositive();
        assertThat(o.get("budgeted").get("minor").asLong()).isPositive();
        assertThat(o.get("goals").asInt()).isPositive();
        assertThat(o.get("next").get("title").asText()).isNotBlank();

        mvc.perform(get("/api/overview").header("Authorization", login("layla"))).andExpect(status().isForbidden());
    }
}
