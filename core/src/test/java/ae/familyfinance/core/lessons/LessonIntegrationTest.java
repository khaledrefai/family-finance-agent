package ae.familyfinance.core.lessons;

import ae.familyfinance.core.support.DemoFamily;
import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The camel's money lessons: a right answer finishes a lesson and gives stars once; parents see progress. */
@AutoConfigureMockMvc
class LessonIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM lesson_done");
        jdbc.update("DELETE FROM points_entry WHERE reason LIKE 'Money lesson:%'");
    }

    private String login(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + DemoFamily.PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(body).get("accessToken").asText();
    }

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions answer(String token, String key, int choice) throws Exception {
        return mvc.perform(post("/api/lessons/" + key + "/answer").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"choice\":" + choice + "}"));
    }

    private int stars(String member) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(points), 0) FROM points_entry WHERE member_id = ?::uuid",
                Integer.class, member);
    }

    @Test
    void aRightAnswerFinishesTheLessonAndGivesStarsOnce() throws Exception {
        String adam = login("adam");
        JsonNode list = read(mvc.perform(get("/api/lessons").header("Authorization", adam)).andExpect(status().isOk()));
        assertThat(list.get("total").asInt()).isEqualTo(LessonCatalogue.LESSONS.size());
        assertThat(list.get("done").asInt()).isZero();
        assertThat(list.get("nextKey").asText()).isEqualTo("needs-wants");
        assertThat(list.get("lessons").get(0).has("answer")).isFalse();     // the right answer stays in the core

        int before = stars(DemoFamily.ADAM.toString());
        JsonNode wrong = read(answer(adam, "needs-wants", 1).andExpect(status().isOk()));
        assertThat(wrong.get("right").asBoolean()).isFalse();
        assertThat(wrong.get("says").asText()).contains("Try again");
        assertThat(wrong.get("starsGiven").asInt()).isZero();

        JsonNode right = read(answer(adam, "needs-wants", 0).andExpect(status().isOk()));
        assertThat(right.get("right").asBoolean()).isTrue();
        assertThat(right.get("starsGiven").asInt()).isEqualTo(LessonCatalogue.STARS);
        assertThat(right.get("doneCount").asInt()).isEqualTo(1);

        // Again: still right, no more stars
        JsonNode again = read(answer(adam, "needs-wants", 0).andExpect(status().isOk()));
        assertThat(again.get("starsGiven").asInt()).isZero();
        assertThat(stars(DemoFamily.ADAM.toString())).isEqualTo(before + LessonCatalogue.STARS);

        JsonNode after = read(mvc.perform(get("/api/lessons").header("Authorization", adam)).andExpect(status().isOk()));
        assertThat(after.get("nextKey").asText()).isEqualTo("save-first");
        assertThat(after.get("lessons").get(0).get("done").asBoolean()).isTrue();
    }

    @Test
    void parentsSeeEachKidsLessonsAndCannotAnswer() throws Exception {
        answer(login("layla"), "compare-prices", 1).andExpect(status().isOk());
        String sara = login("sara");
        JsonNode family = read(mvc.perform(get("/api/lessons/family").header("Authorization", sara)).andExpect(status().isOk()));
        JsonNode layla = null;
        for (JsonNode k : family) {
            if (k.get("name").asText().equals("Layla")) {
                layla = k;
            }
        }
        assertThat(layla).isNotNull();
        assertThat(layla.get("done").asInt()).isEqualTo(1);
        assertThat(layla.get("finished").get(0).asText()).isEqualTo("Same thing, different prices");

        answer(sara, "compare-prices", 1).andExpect(status().isForbidden());
        mvc.perform(get("/api/lessons/family").header("Authorization", login("layla"))).andExpect(status().isForbidden());
    }

    @Test
    void unknownLessonsAndAnswersAreRefused() throws Exception {
        String layla = login("layla");
        answer(layla, "no-such-lesson", 0).andExpect(status().isNotFound());
        answer(layla, "needs-wants", 7).andExpect(status().isBadRequest());
    }
}
