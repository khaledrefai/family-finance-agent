package ae.familyfinance.core.setup;

import ae.familyfinance.core.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Demo only: with sign-up off (the app's default) nobody can make a new family, and the demo family still logs in. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.signup-enabled=false")
class SignupOffIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void signupIsRefusedAndNoFamilyIsMade() throws Exception {
        Long before = jdbc.queryForObject("SELECT count(*) FROM family", Long.class);
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"familyName":"The Off Family","displayName":"Noor","username":"noor-off","password":"family-pass-1"}"""))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM family", Long.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM member WHERE username = 'noor-off'", Long.class)).isZero();
    }

    @Test
    void demoFamilyStillLogsIn() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"sara\",\"password\":\"demo1234\"}"))
                .andExpect(status().isOk());
    }
}
