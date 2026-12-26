package ae.familyfinance.core.setup;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The setup interview: answers to a draft, then one confirm that saves the logins, income, bills and budgets. */
@AutoConfigureMockMvc
class InterviewIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postJson(String url, String token, String body) throws Exception {
        var req = post(url).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    static final String ANSWERS = """
            {"parents":[{"name":"Huda"},{"name":"Khalid"}],
             "children":[{"name":"Mariam","age":12,"inSchool":true,"schoolFeeYearly":"42000","terms":3},
                         {"name":"Sami","age":4,"inSchool":false}],
             "home":{"kind":"RENT","rentYearly":"96000","cheques":4},
             "pay":[{"parent":0,"monthly":"22000","payDay":25},{"parent":1,"monthly":"12000","variable":true,"carefulMonth":"9000","payDay":1}],
             "car":true,"utilitiesMonthly":"800","phoneMonthly":"400","bankNow":"4,200","cashNow":"300","unpaid":["PHONE"]}""";

    @Test
    void a_new_family_is_set_up_from_the_interview_in_one_confirm() throws Exception {
        JsonNode signup = read(postJson("/api/auth/signup", null, """
                {"familyName":"The Nasser Family","displayName":"Huda","username":"hudai%s","password":"family-pass-1"}"""
                .formatted(tag)).andExpect(status().isCreated()));
        String huda = "Bearer " + signup.get("accessToken").asText();

        JsonNode draft = read(postJson("/api/setup/interview/draft", huda, "{\"answers\":" + ANSWERS + "}")
                .andExpect(status().isOk()));
        assertThat(draft.at("/draft/people").size()).isEqualTo(4);
        assertThat(draft.at("/usernames/child-0").asText()).startsWith("mariam.nasser");
        assertThat(draft.at("/draft/bills").size()).isEqualTo(4); // rent, school fees, DEWA, phone (no car loan given)
        assertThat(draft.at("/draft/pocket").size()).isEqualTo(1);
        // Nothing saved yet
        assertThat(jdbc.queryForObject("SELECT count(*) FROM income i JOIN member m ON m.family_id = i.family_id WHERE m.id = ?",
                Long.class, UUID.fromString(signup.get("memberId").asText()))).isZero();

        // Without consent for Mariam, nothing is saved
        String logins = """
                [{"key":"parent-1","username":"khalidi%1$s","password":"family-pass-2"},
                 {"key":"child-0","username":"mariami%1$s","password":"mariam1","consent":%2$s}]""";
        postJson("/api/setup/interview/confirm", huda, "{\"answers\":" + ANSWERS + ",\"logins\":"
                + logins.formatted(tag, "false") + "}").andExpect(status().isBadRequest());
        postJson("/api/setup/interview/confirm", huda, "{\"answers\":" + ANSWERS + ",\"logins\":"
                + logins.formatted(tag, "true") + ",\"lines\":[{\"category\":\"GROCERIES\",\"amount\":\"2500\"}]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next").value("PLAN"))
                .andExpect(jsonPath("$.parents").value(2))
                .andExpect(jsonPath("$.kids").value(1))
                .andExpect(jsonPath("$.incomes").value(2))
                .andExpect(jsonPath("$.commitments").value(4))
                .andExpect(jsonPath("$.budgets").value(2)); // groceries as changed, and Mariam's pocket money

        // Today's money is saved as typed accounts, and the unpaid phone bill is due now
        UUID family = UUID.fromString(jdbc.queryForObject("SELECT family_id::text FROM member WHERE id = ?", String.class,
                UUID.fromString(signup.get("memberId").asText())));
        assertThat(jdbc.queryForObject("SELECT sum(balance_minor) FROM money_account WHERE family_id = ?", Long.class, family))
                .isEqualTo(450_000);
        assertThat(jdbc.queryForObject("SELECT next_due_on FROM commitment WHERE family_id = ? AND name = 'Phone and internet'",
                java.time.LocalDate.class, family)).isEqualTo(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dubai")));

        // Mariam can log in, and a second confirm is refused
        postJson("/api/auth/login", null, "{\"username\":\"mariami" + tag + "\",\"password\":\"mariam1\"}")
                .andExpect(status().isOk());
        postJson("/api/setup/interview/confirm", huda, "{\"answers\":" + ANSWERS + ",\"logins\":"
                + logins.formatted(tag, "true") + "}").andExpect(status().isConflict());
    }
}
