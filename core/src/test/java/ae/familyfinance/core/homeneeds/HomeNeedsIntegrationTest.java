package ae.familyfinance.core.homeneeds;

import ae.familyfinance.core.pricing.PricingService;
import ae.familyfinance.core.pricing.ReplaySource;
import ae.familyfinance.core.support.DemoFamily;
import ae.familyfinance.core.support.PostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Postponed home needs and this week's groceries through the real API, with SerpApi replaced by recorded answers.
 */
@AutoConfigureMockMvc
class HomeNeedsIntegrationTest extends PostgresIntegrationTest {

    static final String SEEDED = "('Vacuum cleaner', 'Bed sheets for the kids'' rooms', 'Water filter cartridges')";
    static final String CASH_OR_CARD = "00000000-0000-0000-0000-0000000000e3";

    @TestConfiguration
    static class Replay {
        @Bean
        @Primary
        ReplaySource replaySource() {
            return new ReplaySource();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReplaySource replay;
    @Autowired PricingService pricing;

    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM demo_order");
        jdbc.update("UPDATE home_need SET status = 'WAITING', bought_on = NULL, payment_id = NULL, best_minor = NULL,"
                    + " best_store = NULL, best_title = NULL, best_link = NULL WHERE name IN " + SEEDED);
        jdbc.update("DELETE FROM home_need WHERE name NOT IN " + SEEDED);
        jdbc.update("DELETE FROM ledger_transaction WHERE category IN ('HOME', 'GROCERIES') AND source = 'MANUAL'");
        jdbc.update("DELETE FROM price_search_cache");
        jdbc.update("DELETE FROM meal_plan");
        replay.searches.clear();
        pricing.useMode(PricingService.Mode.LIVE);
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

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b, String token,
                               String body) throws Exception {
        return mvc.perform(b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void theDemoFamilysPostponedNeedsAreCheckedAgainstWhatIsFree() throws Exception {
        String sara = login("sara");
        JsonNode board = read(mvc.perform(get("/api/home-needs").header("Authorization", sara)).andExpect(status().isOk()));

        assertThat(board.get("waiting")).hasSize(3);
        JsonNode first = board.get("waiting").get(0);
        assertThat(first.get("name").asText()).isEqualTo("Vacuum cleaner");
        assertThat(first.get("monthsWaiting").asInt()).isEqualTo(1);
        assertThat(first.get("waitingSince").asText()).isNotBlank();
        assertThat(first.get("price").get("minor").asLong()).isEqualTo(45000);
        assertThat(first.get("fit").asText()).isIn("FITS", "TIGHT", "WAIT");
        assertThat(board.get("facts").get(0).asText()).contains("free");
    }

    @Test
    void addMoveUpBuyAndUndo() throws Exception {
        String sara = login("sara");
        JsonNode board = read(send(post("/api/home-needs"), sara,
                "{\"name\":\"Ironing board\",\"estimate\":\"95\"}").andExpect(status().isOk()));
        assertThat(names(board)).endsWith("Ironing board");

        send(post("/api/home-needs"), sara, "{\"name\":\"ironing board\"}").andExpect(status().isConflict());
        send(post("/api/home-needs"), sara, "{\"name\":\"Rug\",\"plannedFor\":\"2099-01\"}").andExpect(status().isBadRequest());

        String id = board.get("waiting").get(3).get("id").asText();
        board = read(send(patch("/api/home-needs/" + id), sara, "{\"up\":true}").andExpect(status().isOk()));
        assertThat(names(board).get(2)).isEqualTo("Ironing board");

        JsonNode bought = read(send(post("/api/home-needs/" + id + "/bought"), sara,
                "{\"amount\":\"89\",\"store\":\"Ace\",\"paidFromAccountId\":\"" + CASH_OR_CARD + "\"}").andExpect(status().isOk()));
        assertThat(bought.get("payment").get("category").asText()).isEqualTo("HOME");
        assertThat(bought.get("payment").get("amount").get("minor").asLong()).isEqualTo(8900);
        assertThat(names(bought.get("board"))).doesNotContain("Ironing board");
        assertThat(bought.get("board").get("bought").get(0).get("name").asText()).isEqualTo("Ironing board");
        Integer payments = jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'HOME' AND description = 'Ironing board'", Integer.class);
        assertThat(payments).isEqualTo(1);

        board = read(send(delete("/api/home-needs/" + id + "/bought"), sara, "").andExpect(status().isOk()));
        assertThat(names(board)).contains("Ironing board");
        payments = jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'HOME' AND description = 'Ironing board'", Integer.class);
        assertThat(payments).isZero();

        board = read(send(delete("/api/home-needs/" + id), sara, "").andExpect(status().isOk()));
        assertThat(names(board)).doesNotContain("Ironing board");
    }

    @Test
    void kidsCantSeeTheList() throws Exception {
        mvc.perform(get("/api/home-needs").header("Authorization", login("layla"))).andExpect(status().isForbidden());
    }

    @Test
    void aNeedsPriceSearchIsKeptAndItsOfferCanBeBought() throws Exception {
        String sara = login("sara");
        String id = read(send(post("/api/home-needs"), sara, "{\"name\":\"washing powder\"}").andExpect(status().isOk()))
                .get("waiting").get(3).get("id").asText();
        JsonNode priced = read(send(post("/api/home-needs/" + id + "/prices"), sara, "{}").andExpect(status().isOk()));
        JsonNode best = priced.get("comparison").get("best");
        assertThat(best).isNotNull();
        JsonNode need = priced.get("board").get("waiting").get(3);
        assertThat(need.get("best").get("minor").asLong()).isEqualTo(best.get("total").get("minor").asLong());
        assertThat(need.get("bestStore").asText()).isEqualTo(best.get("store").asText());

        JsonNode bought = read(send(post("/api/home-needs/" + id + "/bought"), sara,
                "{\"comparisonId\":\"" + priced.get("comparison").get("id").asText() + "\",\"offerKey\":\""
                + best.get("key").asText() + "\",\"paidFromAccountId\":\"" + CASH_OR_CARD + "\"}").andExpect(status().isOk()));
        assertThat(bought.get("payment").get("amount").get("minor").asLong()).isEqualTo(best.get("total").get("minor").asLong());
        assertThat(bought.get("payment").get("merchant").asText()).isEqualTo(best.get("store").asText());
    }

    @Test
    void thisWeeksGroceriesArePricedLinePerLineWithOneSearchEach() throws Exception {
        String sara = login("sara");
        send(put("/api/meals/saved"), sara, "{}").andExpect(status().isOk());
        JsonNode saved = read(mvc.perform(get("/api/meals/saved").header("Authorization", sara)).andExpect(status().isOk()));
        int listLines = saved.get("plan").get("list").size();

        JsonNode shop = read(send(post("/api/meals/shop"), sara, "{\"extras\":[\"washing powder\"]}").andExpect(status().isOk()));
        assertThat(shop.get("lines")).hasSize(listLines + 1);
        assertThat(replay.searches).hasSize(listLines + 1);  // no re-checks
        JsonNode powder = shop.get("lines").get(listLines);
        assertThat(powder.get("typed").asBoolean()).isTrue();
        assertThat(powder.get("store").asText()).isEqualTo("Lulu Hypermarket");
        assertThat(powder.get("cost").get("minor").asLong()).isEqualTo(2900);
        assertThat(shop.get("found").asInt()).isEqualTo(1);
        assertThat(shop.get("source").asText()).isEqualTo("LIVE");
        // Only the powder was found: the rest stay at saved prices, so the total is the whole list
        assertThat(shop.get("total").get("minor").asLong())
                .isEqualTo(saved.get("plan").get("shopping").get("minor").asLong() + 2900);
        assertThat(shop.get("shops").get(0).get("store").asText()).isEqualTo("Lulu Hypermarket");

        // A second look within the week reuses the searches
        replay.searches.clear();
        send(post("/api/meals/shop"), sara, "{\"extras\":[\"washing powder\"]}").andExpect(status().isOk());
        assertThat(replay.searches).hasSize(listLines);  // the empty answers aren't cached; the powder is
    }

    @Test
    void buyItForMePlacesADemoOrderAndCancelPutsItBack() throws Exception {
        String sara = login("sara");
        String id = read(send(post("/api/home-needs"), sara, "{\"name\":\"washing powder\"}").andExpect(status().isOk()))
                .get("waiting").get(3).get("id").asText();
        JsonNode priced = read(send(post("/api/home-needs/" + id + "/prices"), sara, "{}").andExpect(status().isOk()));
        JsonNode best = priced.get("comparison").get("best");

        JsonNode placed = read(send(post("/api/orders/home-need"), sara, "{\"needId\":\"" + id + "\",\"comparisonId\":\""
                + priced.get("comparison").get("id").asText() + "\",\"offerKey\":\"" + best.get("key").asText()
                + "\",\"paidFromAccountId\":\"" + CASH_OR_CARD + "\"}").andExpect(status().isOk()));
        JsonNode order = placed.get("order");
        assertThat(order.get("ref").asText()).startsWith("DEMO-");
        assertThat(order.get("status").asText()).isEqualTo("PLACED");
        assertThat(order.get("store").asText()).isEqualTo(best.get("store").asText());
        assertThat(order.get("total").get("minor").asLong()).isEqualTo(best.get("total").get("minor").asLong());
        assertThat(order.get("note").asText()).contains("no real order");
        assertThat(names(placed.get("board"))).doesNotContain("washing powder");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'HOME' AND description = 'washing powder'",
                Integer.class)).isEqualTo(1);

        JsonNode list = read(mvc.perform(get("/api/orders").header("Authorization", sara)).andExpect(status().isOk()));
        assertThat(list.get(0).get("id").asText()).isEqualTo(order.get("id").asText());

        JsonNode cancelled = read(send(delete("/api/orders/" + order.get("id").asText()), sara, "").andExpect(status().isOk()));
        assertThat(cancelled.get("status").asText()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'HOME' AND description = 'washing powder'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM home_need WHERE id = ?::uuid", String.class, id)).isEqualTo("WAITING");
        send(delete("/api/orders/" + order.get("id").asText()), sara, "").andExpect(status().isConflict());
    }

    @Test
    void thisWeeksGroceriesCanBeOrderedAtTheCheapestShopsWithoutNewSearches() throws Exception {
        String sara = login("sara");
        send(put("/api/meals/saved"), sara, "{}").andExpect(status().isOk());
        send(post("/api/meals/shop"), sara, "{\"extras\":[\"washing powder\"]}").andExpect(status().isOk());
        replay.searches.clear();

        JsonNode order = read(send(post("/api/orders/groceries"), sara, "{\"extras\":[\"washing powder\"],\"paidFromAccountId\":\""
                + CASH_OR_CARD + "\"}").andExpect(status().isOk()));
        assertThat(order.get("kind").asText()).isEqualTo("GROCERIES");
        assertThat(order.get("items")).hasSize(1);
        assertThat(order.get("store").asText()).isEqualTo("Lulu Hypermarket");
        assertThat(order.get("total").get("minor").asLong()).isEqualTo(2900);
        assertThat(order.get("left").size()).isGreaterThan(0);  // the dinners' lines no shop had
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'GROCERIES' AND description LIKE '%demo order%'",
                Integer.class)).isEqualTo(1);
        // Only the lines no search found are searched again (an empty answer isn't kept); the powder's search is reused
        assertThat(replay.searches).doesNotContain("washing powder");

        send(post("/api/orders/groceries"), sara, "{\"extras\":[\"washing powder\"],\"store\":\"Nowhere Mart\",\"paidFromAccountId\":\""
                + CASH_OR_CARD + "\"}").andExpect(status().isBadRequest());
        send(delete("/api/orders/" + order.get("id").asText()), sara, "").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger_transaction WHERE category = 'GROCERIES' AND description LIKE '%demo order%'",
                Integer.class)).isZero();
        send(post("/api/orders/groceries"), login("layla"), "{\"paidFromAccountId\":\"" + CASH_OR_CARD + "\"}")
                .andExpect(status().isForbidden());
    }

    @Test
    void groceriesNeedAListOrSomethingTypedIn() throws Exception {
        send(post("/api/meals/shop"), login("sara"), "{}").andExpect(status().isBadRequest());
        send(post("/api/meals/shop"), login("adam"), "{}").andExpect(status().isForbidden());
    }

    private static List<String> names(JsonNode board) {
        List<String> out = new ArrayList<>();
        board.get("waiting").forEach(n -> out.add(n.get("name").asText()));
        return out;
    }
}
