package ae.familyfinance.core.meals;

import ae.familyfinance.core.audit.AgentRunFilter;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.family.UaeOnly;
import ae.familyfinance.core.meals.MealsService.Board;
import ae.familyfinance.core.meals.MealsService.PlanView;
import ae.familyfinance.core.meals.MealsService.ProfileChange;
import ae.familyfinance.core.meals.MealsService.ProfileView;
import ae.familyfinance.core.meals.MealsService.Saved;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** The weekly dinner plan with its shopping list, and who eats what. */
@RestController
@RequestMapping("/api/meals")
public class MealsController {

    private final MealsService meals;
    private final GroceryShopService shop;
    private final UaeOnly uae;

    public MealsController(MealsService meals, GroceryShopService shop, UaeOnly uae) {
        this.meals = meals;
        this.shop = shop;
        this.uae = uae;
    }

    /** {@code extras}: things to buy this week that aren't on the dinners' list ("washing powder"). */
    public record ShopBody(@Size(max = GroceryShopService.MAX_EXTRAS) List<@Size(max = 80) String> extras) {
    }

    /**
     * Parents: this week's shopping list priced in the shops (one search per line, reused for a week), the cheapest
     * shop for each line and what the list costs in one place. Nothing is bought or recorded here.
     */
    @PostMapping("/shop")
    public GroceryShopService.GroceryPrices shop(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody(required = false) ShopBody body) {
        CurrentMember me = CurrentMember.from(jwt);
        uae.require(me.familyId(), "Grocery prices come from UAE shops, so they");
        return shop.prices(me, body == null ? List.of() : body.extras());
    }

    private static final String UAE_ONLY = "Weekly dinners use UAE supermarket prices, so they";

    /**
     * {@code keys}: dinners for the cooking nights in order (empty = the engine picks). {@code deliveryDays}: busy
     * nights this week; {@code deliveryKeys}: what to order on them (empty = the cheapest that suits everyone).
     */
    public record PlanBody(@Size(max = 7) List<@Size(max = 40) String> keys, @Size(max = 7) Set<LocalDate> deliveryDays,
                           @Size(max = 7) List<@Size(max = 40) String> deliveryKeys) {
    }

    public record ProfilesBody(@NotNull @Size(min = 1, max = 12) List<@Valid @NotNull ProfileChange> members) {
    }

    /** Parents: the week, the grocery money, who eats what, the saved recipes with this family's cost, the saved week. */
    @GetMapping
    public Board board(@AuthenticationPrincipal Jwt jwt) {
        CurrentMember me = CurrentMember.from(jwt);
        uae.require(me.familyId(), UAE_ONLY);
        return meals.board(me);
    }

    /** Parents (and the Planner agent for them): a week of dinners from today, checked by the engine. */
    @PostMapping("/plan")
    public PlanView plan(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PlanBody body) {
        uae.require(CurrentMember.from(jwt).familyId(), UAE_ONLY);
        return meals.plan(CurrentMember.from(jwt), body.keys(), body.deliveryDays(), body.deliveryKeys());
    }

    /** Any member: the saved week (204 when there is none). Kids get the dinners only. */
    @GetMapping("/saved")
    public ResponseEntity<Saved> saved(@AuthenticationPrincipal Jwt jwt) {
        CurrentMember me = CurrentMember.from(jwt);
        Saved s = uae.applies(me.familyId()) ? meals.saved(me) : null;
        return s == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(s);
    }

    /** A parent saves the week, in the app. The family hears what's for dinner. */
    @PutMapping("/saved")
    public Saved save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PlanBody body, HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can save the family's dinners, in the app");
        uae.require(CurrentMember.from(jwt).familyId(), UAE_ONLY);
        return meals.save(CurrentMember.from(jwt), body.keys(), body.deliveryDays(), body.deliveryKeys());
    }

    /** A parent changes who eats what (halal, vegetarian, vegan, dislikes), in the app. Allergies stay family rules. */
    @PutMapping("/profiles")
    public List<ProfileView> profiles(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ProfilesBody body,
                                      HttpServletRequest http) {
        AgentRunFilter.refuseAgentCall(http, "Only a parent can change what the family eats, in the app");
        return meals.updateProfiles(CurrentMember.from(jwt), body.members());
    }
}
