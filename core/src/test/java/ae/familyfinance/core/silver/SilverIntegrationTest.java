package ae.familyfinance.core.silver;

import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.support.DemoFamily;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * khaled 2026-12-31: "encourage kids to save by buying silver ounce". A kid fills a silver jar from their wallet, a
 * parent buys the coin with it, and the coin shows at today's price. A child never records the coin.
 */
@AutoConfigureMockMvc
class SilverIntegrationTest extends PostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private final String tag = UUID.randomUUID().toString().substring(0, 6);

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String token, String body) throws Exception {
        req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(token == null ? req : req.header("Authorization", token));
    }

    private String login(String username) throws Exception {
        return "Bearer " + read(send(post("/api/auth/login"), null,
                "{\"username\":\"" + username + "\",\"password\":\"" + DemoFamily.PASSWORD + "\"}")
                .andExpect(status().isOk())).get("accessToken").asText();
    }

    private record Fam(String parent, String kid, UUID kidId, UUID wallet) {
    }

    /** A fresh family: a parent, and a kid with AED 200 in the wallet and AED 25 a week pocket money. */
    private Fam family() throws Exception {
        JsonNode signup = read(send(post("/api/auth/signup"), null, """
                {"displayName":"Huda","username":"sv%s","password":"family-pass-1"}""".formatted(tag))
                .andExpect(status().isCreated()));
        String parent = "Bearer " + signup.get("accessToken").asText();
        UUID family = jdbc.queryForObject("SELECT family_id FROM member WHERE username = ?", UUID.class, "sv" + tag);
        UUID kid = UUID.randomUUID();
        // The demo password's hash, so the kid can log in with it
        jdbc.update("""
                INSERT INTO member (id, family_id, display_name, role, age_band, username, password_hash)
                SELECT ?, ?, 'Mariam', 'CHILD', 'PRETEEN_10_12', ?, password_hash FROM member WHERE id = ?
                """, kid, family, "svk" + tag, DemoFamily.LAYLA);
        UUID parentId = jdbc.queryForObject("SELECT id FROM member WHERE username = ?", UUID.class, "sv" + tag);
        jdbc.update("INSERT INTO consent (family_id, subject_member_id, granted_by_id, purpose) VALUES (?, ?, ?, 'CHILD_ACCOUNT')",
                family, kid, parentId);
        UUID wallet = UUID.randomUUID();
        jdbc.update("INSERT INTO demo_wallet (id, family_id, member_id) VALUES (?, ?, ?)", wallet, family, kid);
        jdbc.update("INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description) VALUES (?, 'POCKET_MONEY', 20000, 'Pocket money')", wallet);
        jdbc.update("""
                INSERT INTO budget (family_id, member_id, category, period, limit_minor, bucket)
                VALUES (?, ?, 'POCKET_MONEY', 'WEEKLY', 2500, 'EVERYDAY')
                """, family, kid);
        return new Fam(parent, login("svk" + tag), kid, wallet);
    }

    private long wallet(UUID wallet) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor), 0) FROM demo_wallet_entry WHERE wallet_id = ?",
                Long.class, wallet);
    }

    @Test
    void a_kid_fills_the_jar_from_the_wallet_and_a_parent_buys_the_coin() throws Exception {
        Fam f = family();

        JsonNode start = read(mvc.perform(get("/api/silver").header("Authorization", f.kid())).andExpect(status().isOk()));
        assertThat(start.get("price").get("perOunce").get("minor").asLong()).isEqualTo(15525);
        assertThat(start.get("price").get("sample").asBoolean()).isTrue();
        assertThat(start.get("jar").isNull()).isTrue();
        assertThat(start.get("weeksForOne").asInt()).isEqualTo(7); // 155.25 / 25 a week, rounded up
        assertThat(start.get("note").asText()).contains("go up and down");

        JsonNode saved = read(send(post("/api/silver/save"), f.kid(), "{\"amount\":\"100\"}").andExpect(status().isOk()));
        assertThat(saved.get("jar").get("saved").get("minor").asLong()).isEqualTo(10000);
        assertThat(saved.get("jar").get("left").get("minor").asLong()).isEqualTo(5525);
        assertThat(saved.get("jar").get("percent").asInt()).isEqualTo(64);
        assertThat(saved.get("jar").get("ready").asBoolean()).isFalse();
        assertThat(saved.get("jar").get("weeksLeft").asInt()).isEqualTo(3);
        assertThat(wallet(f.wallet())).isEqualTo(10000);

        // More than the wallet holds is refused; taking some back is fine
        send(post("/api/silver/save"), f.kid(), "{\"amount\":\"150\"}").andExpect(status().isBadRequest());
        send(post("/api/silver/take-back"), f.kid(), "{\"amount\":\"10\"}").andExpect(status().isOk());
        send(post("/api/silver/take-back"), f.kid(), "{\"amount\":\"500\"}").andExpect(status().isBadRequest());
        JsonNode full = read(send(post("/api/silver/save"), f.kid(), "{\"amount\":\"70\"}").andExpect(status().isOk()));
        assertThat(full.get("jar").get("saved").get("minor").asLong()).isEqualTo(16000);
        assertThat(full.get("jar").get("ready").asBoolean()).isTrue();
        assertThat(full.get("jar").get("percent").asInt()).isEqualTo(100);
        assertThat(wallet(f.wallet())).isEqualTo(4000);

        // A child never records the coin, and a parent can't move the kid's money
        send(post("/api/silver/" + f.kidId() + "/bought"), f.kid(), "{\"paid\":\"158\"}").andExpect(status().isForbidden());
        send(post("/api/silver/save"), f.parent(), "{\"amount\":\"5\"}").andExpect(status().isForbidden());

        // The parent's list shows the jar is ready
        JsonNode fam = read(mvc.perform(get("/api/silver/family").header("Authorization", f.parent())).andExpect(status().isOk()));
        assertThat(fam).hasSize(1);
        assertThat(fam.get(0).get("jar").get("ready").asBoolean()).isTrue();

        // Bought at the shop for 158: the jar pays 158, the 2 left goes back to the wallet, +5 stars
        JsonNode coin = read(send(post("/api/silver/" + f.kidId() + "/bought"), f.parent(), "{\"paid\":\"158\"}")
                .andExpect(status().isOk()));
        assertThat(coin.get("jar").isNull()).isTrue();
        assertThat(coin.get("ounces").asInt()).isEqualTo(1);
        assertThat(coin.get("coins").get(0).get("paid").get("minor").asLong()).isEqualTo(15800);
        assertThat(coin.get("coins").get(0).get("fromJar").get("minor").asLong()).isEqualTo(15800);
        assertThat(coin.get("coinsValue").get("minor").asLong()).isEqualTo(15525);
        assertThat(wallet(f.wallet())).isEqualTo(4200);
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(points), 0) FROM points_entry WHERE member_id = ? AND reason = 'Saved for a silver coin'",
                Integer.class, f.kidId())).isEqualTo(5);
        // No jar left to buy from
        send(post("/api/silver/" + f.kidId() + "/bought"), f.parent(), "{\"paid\":\"158\"}").andExpect(status().isBadRequest());

        // The parent types the shop's price: the coin is valued at it
        send(post("/api/silver/price"), f.parent(), "{\"perOunce\":\"160\"}").andExpect(status().isOk());
        send(post("/api/silver/price"), f.kid(), "{\"perOunce\":\"1\"}").andExpect(status().isForbidden());
        JsonNode after = read(mvc.perform(get("/api/silver").header("Authorization", f.kid())).andExpect(status().isOk()));
        assertThat(after.get("coinsValue").get("minor").asLong()).isEqualTo(16000);
        assertThat(after.get("price").get("sample").asBoolean()).isFalse();
    }

    @Test
    void a_kid_only_sees_their_own_silver() throws Exception {
        Fam f = family();
        mvc.perform(get("/api/silver?memberId=" + DemoFamily.LAYLA).header("Authorization", f.kid())).andExpect(status().isForbidden());
        mvc.perform(get("/api/silver?memberId=" + DemoFamily.LAYLA).header("Authorization", f.parent())).andExpect(status().isNotFound());
        mvc.perform(get("/api/silver/family").header("Authorization", f.kid())).andExpect(status().isForbidden());
    }

    @Test
    void the_jar_sums() {
        SilverEngine.Jar j = SilverEngine.jar(Money.aed(15500), Money.aed(15525), 2500);
        assertThat(j.percent()).isEqualTo(99); // rounds to 100, but it isn't full yet
        assertThat(j.ready()).isFalse();
        assertThat(j.weeksLeft()).isEqualTo(1);
        assertThat(SilverEngine.jar(Money.aed(0), Money.aed(15525), 0).weeksLeft()).isNull();
    }
}
