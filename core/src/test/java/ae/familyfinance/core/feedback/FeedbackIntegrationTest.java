package ae.familyfinance.core.feedback;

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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Feedback and the "would you pay?" interview: who can answer, who can see results, and the demo family left out. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.feedback.admins=Sara")   // a test-only owner; never a demo username in production
class FeedbackIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private String tag;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM app_feedback");
        jdbc.update("DELETE FROM parent_interview");
        jdbc.update("DELETE FROM demo_tester_answer");
        tag = UUID.randomUUID().toString().substring(0, 8);
    }

    private String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(body).get("accessToken").asText();
    }

    private String signUp(String who) throws Exception {
        String body = mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                        {"familyName":"The Test Family","displayName":"Huda","username":"%s","password":"family-pass-1",
                         "email":"huda@example.com"}""".formatted(who)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(body).get("accessToken").asText();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, String token, String body) {
        return r.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String interview(String wouldPay, int price, int recommend) {
        return """
                {"trackToday":"SPREADSHEET","hardestPart":"Kids, buying things, \\"now\\"","mostUseful":"KIDS_ASK",
                 "wouldPay":"%s","maxMonthlyAed":%d,"worthPayingFor":"=cheaper school shopping","recommend":%d,
                 "followUpOk":true}""".formatted(wouldPay, price, recommend);
    }

    @Test
    void parentsAndKidsGiveFeedbackParentsAnswerOnceAndOnlyTheOwnerSeesRealFamilies() throws Exception {
        String real = signUp("fb" + tag);
        String sara = login("sara", DemoFamily.PASSWORD);
        String layla = login("layla", DemoFamily.PASSWORD);

        // Quick feedback: a parent's 1-5, a kid's three faces (1, 3, 5) only
        mvc.perform(as(post("/api/feedback"), real, "{\"rating\":4,\"comment\":\"Love the kids asking first\",\"screen\":\"/parent/family\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(as(post("/api/feedback"), layla, "{\"rating\":5,\"liked\":\"CAMEL\",\"comment\":\"the camel!\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(as(post("/api/feedback"), layla, "{\"rating\":4}")).andExpect(status().isBadRequest());
        mvc.perform(as(post("/api/feedback"), real, "{\"rating\":6}")).andExpect(status().isBadRequest());

        // An agent run cannot give feedback or answer for a parent
        String run = json.readTree(mvc.perform(as(post("/api/agent-runs"), real,
                        "{\"agent\":\"PLANNER\",\"triggerKind\":\"SCHEDULE\",\"inputSummary\":\"test\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asText();
        mvc.perform(as(post("/api/feedback"), real, "{\"rating\":5}").header("X-Agent-Run-Id", run))
                .andExpect(status().isForbidden());
        mvc.perform(as(put("/api/feedback/interview"), real, interview("YES", 19, 9)).header("X-Agent-Run-Id", run))
                .andExpect(status().isForbidden());

        // The interview: parents only, one set per parent (saving again replaces it), prices from the list only
        mvc.perform(get("/api/feedback/interview").header("Authorization", real)).andExpect(status().isNoContent());
        mvc.perform(as(put("/api/feedback/interview"), layla, interview("YES", 19, 9))).andExpect(status().isForbidden());
        mvc.perform(as(put("/api/feedback/interview"), real, interview("YES", 15, 9))).andExpect(status().isBadRequest());
        mvc.perform(as(put("/api/feedback/interview"), real, interview("MAYBE", 9, 7))).andExpect(status().isOk());
        mvc.perform(as(put("/api/feedback/interview"), real, interview("YES", 29, 9))).andExpect(status().isOk());
        mvc.perform(get("/api/feedback/interview").header("Authorization", real))
                .andExpect(status().isOk()).andExpect(jsonPath("$.wouldPay").value("YES"))
                .andExpect(jsonPath("$.maxMonthlyAed").value(29));
        // The demo family can answer (judges try it), but is never counted
        mvc.perform(as(put("/api/feedback/interview"), sara, interview("NO", 0, 2))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM parent_interview", Long.class)).isEqualTo(2);

        // Results: only the owner's username (FEEDBACK_ADMINS); /api/me tells the app
        mvc.perform(get("/api/feedback/results").header("Authorization", real)).andExpect(status().isForbidden());
        mvc.perform(get("/api/me").header("Authorization", real)).andExpect(jsonPath("$.feedbackAdmin").value(false));
        mvc.perform(get("/api/me").header("Authorization", sara)).andExpect(jsonPath("$.feedbackAdmin").value(true));
        JsonNode r = json.readTree(mvc.perform(get("/api/feedback/results").header("Authorization", sara))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.get("interviews").asInt()).isEqualTo(1);
        assertThat(r.get("families").asInt()).isEqualTo(1);
        assertThat(r.get("payPlannedPriceOrMore").asInt()).isEqualTo(1);
        assertThat(r.get("payPlannedPriceOrMorePercent").asInt()).isEqualTo(100);
        assertThat(r.get("medianMaxMonthlyAed").asInt()).isEqualTo(29);
        assertThat(r.get("nps").asInt()).isEqualTo(100);
        assertThat(r.get("parentRatings").asInt()).isEqualTo(1);
        assertThat(r.get("kidRatings").asInt()).isZero();   // Layla is in the demo family
        assertThat(r.get("comments").size()).isEqualTo(1);

        // CSV: real families only, the email only because they said yes to a follow-up, formulas defused
        String csv = mvc.perform(get("/api/feedback/export.csv").header("Authorization", sara))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(csv.lines().count()).isEqualTo(2);
        assertThat(csv).contains("huda@example.com").contains("\"Kids, buying things, \"\"now\"\"\"")
                .contains("'=cheaper school shopping").doesNotContain("Sara");
        String fb = mvc.perform(get("/api/feedback/export.csv?what=feedback").header("Authorization", sara))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(fb).contains("Love the kids asking first").doesNotContain("the camel!");
    }

    @Test
    void demoTestersAnswerWithoutAnAccountAndAreCountedApart() throws Exception {
        String sara = login("sara", DemoFamily.PASSWORD);
        String body = """
                {"answers":%s,"name":"Mona","contact":"+971 50 000 0000","website":""}""".formatted(interview("YES", 19, 10));
        // No login needed; an old token in the browser does not get in the way
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Forwarded-For", "203.0.113.7")).andExpect(status().isNoContent());
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", "Bearer expired.token.here")
                .header("X-Forwarded-For", "203.0.113.8")).andExpect(status().isNoContent());
        // A bot that fills the hidden field is thanked, and nothing is kept
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"website\":\"\"", "\"website\":\"http://spam\""))
                .header("X-Forwarded-For", "203.0.113.9")).andExpect(status().isNoContent());
        // Bad answers and a sixth set from one address in a day are refused
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"maxMonthlyAed\":19", "\"maxMonthlyAed\":15"))).andExpect(status().isBadRequest());
        for (int i = 0; i < 4; i++) {
            mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON).content(body)
                    .header("X-Forwarded-For", "198.51.100.1")).andExpect(status().isNoContent());
        }
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Forwarded-For", "198.51.100.1")).andExpect(status().isNoContent());
        mvc.perform(post("/api/public/feedback").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Forwarded-For", "198.51.100.1")).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM demo_tester_answer", Long.class)).isEqualTo(7);

        // Counted apart: real families' numbers stay at zero, the demo testers' summary has them
        JsonNode r = json.readTree(mvc.perform(get("/api/feedback/results").header("Authorization", sara))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(r.get("interviews").asInt()).isZero();
        assertThat(r.get("demoTesters").get("interviews").asInt()).isEqualTo(7);
        assertThat(r.get("demoTesters").get("payPlannedPriceOrMorePercent").asInt()).isEqualTo(100);
        assertThat(r.get("demoTesters").get("nps").asInt()).isEqualTo(100);
        String csv = mvc.perform(get("/api/feedback/export.csv?what=demo").header("Authorization", sara))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(csv.lines().count()).isEqualTo(8);
        assertThat(csv).contains("Mona").contains("+971 50 000 0000");
    }

    @Test
    void csvCellsAreQuotedAndFormulasDefused() {
        assertThat(FeedbackService.cell("plain")).isEqualTo("plain");
        assertThat(FeedbackService.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(FeedbackService.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(FeedbackService.cell("-5")).isEqualTo("-5");
        assertThat(FeedbackService.cell(null)).isEmpty();
    }
}
