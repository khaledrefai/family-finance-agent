package ae.familyfinance.core.oauth;

import ae.familyfinance.core.support.DemoFamily;
import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Connecting Claude or ChatGPT: sign-in, what the token may reach, kids' ages, and Disconnect. */
@AutoConfigureMockMvc
class OAuthIntegrationTest extends PostgresIntegrationTest {

    static final String CALLBACK = "https://claude.ai/api/mcp/auth_callback";
    static final String VERIFIER = "a-very-long-pkce-verifier-that-is-at-least-43-characters-long-0123";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void a_parent_connects_reads_cannot_reach_app_only_parts_and_can_be_disconnected() throws Exception {
        String client = register("ChatGPT");
        JsonNode tokens = connect("omar", client);
        String access = tokens.get("access_token").asText();

        mvc.perform(get("/api/overview").header("Authorization", "Bearer " + access)).andExpect(status().isOk());
        // App-only: rules, logins, the list of connections
        mvc.perform(get("/api/rules").header("Authorization", "Bearer " + access)).andExpect(status().isForbidden());
        mvc.perform(get("/api/oauth/connections").header("Authorization", "Bearer " + access)).andExpect(status().isForbidden());

        // Refresh rotates: the old refresh token stops working
        String refresh = tokens.get("refresh_token").asText();
        JsonNode next = token("grant_type=refresh_token&client_id=" + client + "&refresh_token=" + refresh, 200);
        token("grant_type=refresh_token&client_id=" + client + "&refresh_token=" + refresh, 400);

        // Sara sees Omar's connection and switches it off: the assistant's token stops at once
        String sara = login("sara");
        JsonNode list = json.readTree(mvc.perform(get("/api/oauth/connections").header("Authorization", "Bearer " + sara))
                .andReturn().getResponse().getContentAsString());
        String id = null;
        for (JsonNode c : list) if (id == null && "Omar".equals(c.get("memberName").asText())) id = c.get("id").asText();  // newest first
        assertThat(id).isNotNull();
        mvc.perform(delete("/api/oauth/connections/" + id).header("Authorization", "Bearer " + sara)).andExpect(status().isNoContent());
        mvc.perform(get("/api/overview").header("Authorization", "Bearer " + next.get("access_token").asText()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void a_code_works_once_and_only_with_its_pkce_verifier() throws Exception {
        String client = register("ChatGPT");
        String code = code("omar", client);
        token("grant_type=authorization_code&client_id=" + client + "&redirect_uri=" + CALLBACK + "&code=" + code
                + "&code_verifier=" + "x".repeat(50), 400);
        token("grant_type=authorization_code&client_id=" + client + "&redirect_uri=" + CALLBACK + "&code=" + code
                + "&code_verifier=" + VERIFIER, 200);
        token("grant_type=authorization_code&client_id=" + client + "&redirect_uri=" + CALLBACK + "&code=" + code
                + "&code_verifier=" + VERIFIER, 400);
    }

    @Test
    void under_13s_use_the_app_and_teens_cannot_connect_claude() throws Exception {
        approve("adam", register("ChatGPT")).andExpect(status().isForbidden());
        approve("layla", register("Claude")).andExpect(status().isForbidden());
        approve("layla", register("ChatGPT")).andExpect(status().isOk());
    }

    @Test
    void a_childs_assistant_can_never_approve() throws Exception {
        String access = connect("layla", register("ChatGPT")).get("access_token").asText();
        mvc.perform(post("/api/requests/00000000-0000-0000-0000-000000000001/approve").header("Authorization", "Bearer " + access))
                .andExpect(status().isForbidden());
    }

    @Test
    void registration_wants_safe_return_addresses() throws Exception {
        mvc.perform(post("/api/oauth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"redirect_uris\":[\"http://evil.example/cb\"]}")).andExpect(status().isBadRequest());
        mvc.perform(get("/.well-known/oauth-authorization-server")).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ helpers

    String register(String name) throws Exception {
        String body = mvc.perform(post("/api/oauth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"client_name\":\"" + name + "\",\"redirect_uris\":[\"" + CALLBACK + "\"]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("client_id").asText();
    }

    String login(String user) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"" + DemoFamily.PASSWORD + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("accessToken").asText();
    }

    org.springframework.test.web.servlet.ResultActions approve(String user, String client) throws Exception {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        return mvc.perform(post("/api/oauth/authorize").header("Authorization", "Bearer " + login(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":\"" + client + "\",\"redirectUri\":\"" + CALLBACK + "\",\"codeChallenge\":\""
                        + challenge + "\",\"codeChallengeMethod\":\"S256\",\"state\":\"s1\"}"));
    }

    String code(String user, String client) throws Exception {
        String redirect = json.readTree(approve(user, client).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString()).get("redirect").asText();
        var q = UriComponentsBuilder.fromUriString(redirect).build().getQueryParams();
        assertThat(q.getFirst("state")).isEqualTo("s1");
        return q.getFirst("code");
    }

    JsonNode connect(String user, String client) throws Exception {
        return token("grant_type=authorization_code&client_id=" + client + "&redirect_uri=" + CALLBACK + "&code="
                + code(user, client) + "&code_verifier=" + VERIFIER, 200);
    }

    JsonNode token(String form, int expect) throws Exception {
        String body = mvc.perform(post("/api/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED).content(form))
                .andExpect(status().is(expect)).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }
}
