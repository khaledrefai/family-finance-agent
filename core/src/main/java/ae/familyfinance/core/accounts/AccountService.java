package ae.familyfinance.core.accounts;

import ae.familyfinance.core.accounts.CardBillEngine.Bill;
import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.live.LiveKind;
import ae.familyfinance.core.live.Outbox;
import ae.familyfinance.core.money.Money;
import ae.familyfinance.core.money.MoneyView;
import ae.familyfinance.core.plan.Amounts;
import ae.familyfinance.core.plan.BillMatch;
import ae.familyfinance.core.plan.BillPayments;
import ae.familyfinance.core.plan.Cashflow.Line;
import ae.familyfinance.core.plan.CashflowEngine.Projection;
import ae.familyfinance.core.plan.MoneyFacts;
import ae.familyfinance.core.statement.BalanceChecks;
import ae.familyfinance.core.plan.MoneyFacts.AccountFact;
import ae.familyfinance.core.plan.MoneyFacts.Snapshot;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Bank accounts, credit cards and cash, typed in by a parent (no bank links), and payments tagged with what paid them.
 * For each card the engine forecasts the next bill and compares it with the money free on its due date.
 */
@Service
public class AccountService {

    /** Family spending categories for payments a parent types in (kids' categories are in SpendCategory). */
    public static final List<String> CATEGORIES = List.of("GROCERIES", "EATING_OUT", "ENTERTAINMENT", "TRANSPORT",
            "SHOPPING", "HOTEL", "HEALTH", "HOME", "PARENTS_POCKET", "CHARITY", "DEBT", "OTHER");

    /** Pocket money a parent gives a child: it leaves the parent's box and lands in the child's wallet. */
    public static final String POCKET_MONEY = "POCKET_MONEY";

    public record NewAccount(String kind, String label, String last4, UUID ownerId, String balance, LocalDate asOf,
                             boolean savings, String limit, Integer statementDay, Integer dueDay) {
    }

    public record NewPayment(String amount, String description, String merchant, String category, UUID paidFromAccountId,
                             LocalDate occurredOn, UUID transferToAccountId, UUID forMemberId) {
        public NewPayment(String amount, String description, String merchant, String category, UUID paidFromAccountId,
                          LocalDate occurredOn, UUID transferToAccountId) {
            this(amount, description, merchant, category, paidFromAccountId, occurredOn, transferToAccountId, null);
        }
    }

    /** A card's next bill against what is free to pay it. {@code ok} = the bill fits. */
    public record CardBill(LocalDate statementOn, LocalDate dueOn, MoneyView bill, MoneyView freeByDue, boolean ok,
                           MoneyView shortBy, List<Line> why) {
    }

    /**
     * {@code balance}: for a bank account or cash, what is in it now (the running balance); for a card, what is owed.
     * {@code typed}: the balance a parent last typed, on {@code asOf}; {@code sinceTyped}: what payments and moves
     * recorded since then changed it by (null for a card).
     */
    public record AccountView(UUID id, String kind, String label, String last4, UUID ownerId, String ownerName,
                              MoneyView balance, LocalDate asOf, boolean estimated, boolean savings, MoneyView limit,
                              int usedPercent, Integer statementDay, Integer dueDay, CardBill bill, MoneyView typed,
                              MoneyView sinceTyped) {
    }

    /**
     * {@code billCommitmentId}/{@code billDueOn}/{@code billPaid}: the bill payment this payment pays, marked paid so the
     * plan doesn't take it off again (null when it pays no bill).
     */
    public record PaymentView(UUID id, LocalDate occurredOn, String description, String merchant, String category,
                              MoneyView amount, UUID paidFromAccountId, String paidFrom, UUID transferToAccountId,
                              CardBill cardBill, MoneyView leftBefore, String warning, UUID billCommitmentId,
                              LocalDate billDueOn, String billPaid) {
    }

    /**
     * A saved payment (or move between boxes) as the edit screen shows it. {@code move}: a move between the family's own
     * boxes. {@code fullEdit}: amount, date and boxes can change too; a payment read from a statement or receipt keeps
     * the document's amount, date and box, so only its budget and shop change. {@code canDelete}: a typed-in one.
     */
    public record EditablePayment(UUID id, boolean move, LocalDate occurredOn, MoneyView amount, String category,
                                  String categoryLabel, String description, String merchant, UUID paidFromAccountId,
                                  UUID transferToAccountId, String source, boolean fullEdit, boolean canDelete,
                                  String billPaid) {
    }

    /** What a parent changes on a saved payment; null = keep as it is. */
    public record PaymentChange(String amount, String description, String merchant, String category,
                                UUID paidFromAccountId, LocalDate occurredOn, UUID transferToAccountId) {
    }

    /** The card check before a purchase: the bill with the purchase, against what is free on the due date. */
    public record CardCheck(UUID accountId, String card, LocalDate dueOn, MoneyView billNow, MoneyView billWith,
                            MoneyView freeByDue, boolean fits, MoneyView shortBy, String line, List<Line> why) {
    }

    private final MoneyFacts facts;
    private final JdbcClient db;
    private final BillPayments billPayments;
    private final Outbox outbox;
    private final Clock clock;
    private final BalanceChecks checks;

    public AccountService(MoneyFacts facts, JdbcClient db, Clock clock, BalanceChecks checks,
                          BillPayments billPayments, Outbox outbox) {
        this.outbox = outbox;
        this.facts = facts;
        this.db = db;
        this.clock = clock;
        this.checks = checks;
        this.billPayments = billPayments;
    }

    @Transactional(readOnly = true)
    public List<AccountView> list(CurrentMember me) {
        requireParent(me);
        Snapshot s = facts.load(me.familyId());
        return s.accounts().stream().map(a -> view(s, a)).toList();
    }

    @Transactional
    public AccountView create(CurrentMember me, NewAccount in) {
        requireParent(me);
        Snapshot before = facts.load(me.familyId());
        String cur = before.currency();
        String kind = in.kind() == null ? "" : in.kind().toUpperCase(Locale.ROOT);
        if (!List.of("BANK", "CREDIT_CARD", "CASH").contains(kind)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Is it a bank account, a credit card or cash?");
        }
        boolean card = kind.equals("CREDIT_CARD");
        if (in.last4() != null && !in.last4().matches("[0-9]{4}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Only the last 4 digits, please");
        }
        Money balance = in.balance() == null || in.balance().isBlank() || in.balance().trim().matches("0+(\\.0+)?")
                ? Money.zero(cur) : Amounts.parse(in.balance(), cur, card ? "amount owed" : "balance");
        Money limit = card ? Amounts.parse(in.limit(), cur, "card limit") : null;
        if (card && (in.statementDay() == null || in.dueDay() == null
                || in.statementDay() < 1 || in.statementDay() > 31 || in.dueDay() < 1 || in.dueDay() > 31)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A card needs its statement day and due day (1 to 31)");
        }
        if (in.ownerId() != null) {
            db.sql("SELECT id FROM member WHERE id = ? AND family_id = ? AND role = 'PARENT'")
                    .params(in.ownerId(), me.familyId()).query(UUID.class).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Parent not found"));
        }
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO money_account (id, family_id, owner_member_id, kind, label, last4, balance_minor, balance_as_of,
                                           is_savings, limit_minor, statement_day, due_day, currency)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).params(id, me.familyId(), in.ownerId(), kind, label(in.label(), kind), in.last4(), balance.minor(),
                        in.asOf() == null ? LocalDate.now(clock) : in.asOf(), kind.equals("BANK") && in.savings(),
                        limit == null ? null : limit.minor(), card ? in.statementDay() : null, card ? in.dueDay() : null, cur)
                .update();
        checks.record(me.familyId(), id, balance.minor(), null, in.asOf() == null ? LocalDate.now(clock) : in.asOf(),
                me.memberId(), BalanceChecks.How.OPENED);
        Snapshot s = facts.load(me.familyId());
        return view(s, account(s, id));
    }

    /**
     * The family's cash box ("Cash at home"), made with nothing in it when there is none yet, so money can always be
     * moved into cash: a family set up with no cash on hand has no cash box.
     */
    @Transactional
    public AccountView cashBox(CurrentMember me) {
        requireParent(me);
        Snapshot s = facts.load(me.familyId());
        return s.accounts().stream().filter(a -> "CASH".equals(a.kind())).findFirst().map(a -> view(s, a))
                .orElseGet(() -> create(me, new NewAccount("CASH", "Cash at home", null, null, "0", null, false, null,
                        null, null)));
    }

    /** A parent types today's balance (or what is owed on a card). */
    @Transactional
    public AccountView updateBalance(CurrentMember me, UUID id, String balanceText, LocalDate asOf) {
        requireParent(me);
        Snapshot before = facts.load(me.familyId());
        AccountFact a = account(before, id);
        Money balance = balanceText != null && balanceText.trim().matches("0+(\\.0+)?") ? Money.zero(before.currency())
                : Amounts.parse(balanceText, before.currency(), a.isCard() ? "amount owed" : "balance");
        db.sql("""
                UPDATE money_account SET balance_minor = ?, balance_as_of = ?, balance_typed_at = now()
                WHERE id = ? AND family_id = ?
                """).params(balance.minor(), asOf == null ? LocalDate.now(clock) : asOf, id, me.familyId()).update();
        checks.record(me.familyId(), id, balance.minor(), a.isCard() ? null : a.balanceMinor(),
                asOf == null ? LocalDate.now(clock) : asOf, me.memberId(), BalanceChecks.How.TYPED);
        Snapshot s = facts.load(me.familyId());
        return view(s, account(s, id));
    }

    /**
     * A parent types a payment by hand (restaurant, hotel, transport, shopping). It must say what paid it.
     * A move between the family's own boxes is a transfer, never spending: paying a card bill (into the card), taking
     * cash out of the bank (into cash at home), or moving money to another account, a savings account too.
     */
    @Transactional
    public PaymentView logPayment(CurrentMember me, NewPayment in) {
        requireParent(me);
        Snapshot before = facts.load(me.familyId());
        String cur = before.currency();
        if (in.paidFromAccountId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "What paid for it? Pick a card, an account or cash");
        }
        AccountFact from = account(before, in.paidFromAccountId());
        AccountFact to = in.transferToAccountId() == null ? null : account(before, in.transferToAccountId());
        if (to != null && from.isCard()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Money can't be moved out of a credit card here. Move it from a bank account or cash");
        }
        if (to != null && to.id().equals(from.id())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick two different places to move money between");
        }
        Money amount = Amounts.parse(in.amount(), cur, "amount");
        LocalDate today = LocalDate.now(clock);
        LocalDate date = in.occurredOn() == null ? today : in.occurredOn();
        if (date.isAfter(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That date is in the future");
        }
        String category = to != null ? (to.isCard() ? "CARD_PAYMENT" : "TRANSFER")
                : in.category() == null ? "OTHER" : in.category().toUpperCase(Locale.ROOT);
        boolean pocket = to == null && POCKET_MONEY.equals(category);
        Kid kid = null;
        if (pocket) {
            kid = kid(me, in.forMemberId());
        } else if (to == null && !CATEGORIES.contains(category)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of: " + String.join(", ", CATEGORIES));
        }
        // What the account or card had for it before this payment. More than that is still recorded, because it
        // may already have happened, but the parent is told plainly
        Money left = leftIn(before, from, date);
        String warning = left == null ? null : warning(from, left, amount);
        String description = in.description() == null || in.description().isBlank()
                ? (pocket ? "Pocket money for " + kid.name() : to == null ? "Payment"
                : to.isCard() ? "Card payment, " + to.label() : "Moved to " + to.label())
                : in.description().trim();
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO ledger_transaction (id, family_id, member_id, occurred_on, description, merchant, category,
                                                direction, amount_minor, currency, duplicate_hash, source,
                                                paid_from_account_id, transfer_to_account_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'DEBIT', ?, ?, ?, 'MANUAL', ?, ?)
                """).params(id, me.familyId(), me.memberId(), date, cut(description, 255), cut(in.merchant(), 160),
                        category, amount.minor(), cur, hash(me.memberId(), date, amount, description), from.id(),
                        to == null ? null : to.id())
                .update();
        if (pocket) {
            giveToWallet(me, kid, id, amount);
        }
        // A payment that pays a bill (rent, DEWA, school fees) marks that bill paid, so it isn't taken off twice
        BillMatch.Match bill = to != null || pocket ? null
                : billPayments.markFrom(me.familyId(), me.memberId(), id, date, amount.minor(), description, in.merchant());
        Snapshot s = facts.load(me.familyId());
        CardBill cardBill = to != null ? (to.isCard() ? bill(s, to) : null) : from.isCard() ? bill(s, from, billWith(s, from, date)) : null;
        String billPaid = bill == null ? null : billPaidText(bill.name(), bill.dueOn());
        return new PaymentView(id, date, description, in.merchant(), category, MoneyView.of(amount), from.id(),
                from.label(), to == null ? null : to.id(), cardBill, left == null ? null : MoneyView.of(left), warning,
                bill == null ? null : bill.commitmentId(), bill == null ? null : bill.dueOn(), billPaid);
    }

    private record Kid(UUID id, String name) {
    }

    /** The child pocket money is for: one of this family's kids. */
    private Kid kid(CurrentMember me, UUID memberId) {
        if (memberId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Which child is the pocket money for?");
        }
        return db.sql("SELECT id, display_name FROM member WHERE id = ? AND family_id = ? AND role = 'CHILD'")
                .params(memberId, me.familyId())
                .query((rs, n) -> new Kid(rs.getObject(1, UUID.class), rs.getString(2))).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Pocket money can only go to one of your kids"));
    }

    /**
     * Puts the pocket money in the child's wallet (DEMO MONEY), linked to the parent's payment so Undo takes back
     * both. The child's later spending is their own and no family budget counts it, so it is counted once.
     */
    private void giveToWallet(CurrentMember me, Kid kid, UUID ledgerTx, Money amount) {
        db.sql("""
                INSERT INTO demo_wallet (family_id, member_id, currency)
                SELECT id, ?, currency FROM family WHERE id = ?
                ON CONFLICT (member_id) DO NOTHING
                """).params(kid.id(), me.familyId()).update();
        String from = db.sql("SELECT display_name FROM member WHERE id = ?").param(me.memberId())
                .query(String.class).optional().orElse("a parent");
        db.sql("""
                INSERT INTO demo_wallet_entry (wallet_id, kind, amount_minor, description, ledger_transaction_id)
                SELECT id, 'POCKET_MONEY', ?, ?, ? FROM demo_wallet WHERE member_id = ? AND family_id = ?
                """).params(amount.minor(), cut("Pocket money from " + from, 200), ledgerTx, kid.id(), me.familyId())
                .update();
        walletChanged(me.familyId(), kid.id());
    }

    private void walletChanged(UUID family, UUID child) {
        long balance = db.sql("""
                SELECT COALESCE(SUM(e.amount_minor), 0) FROM demo_wallet_entry e
                JOIN demo_wallet w ON w.id = e.wallet_id WHERE w.member_id = ? AND w.family_id = ?
                """).params(child, family).query(Long.class).single();
        String currency = db.sql("SELECT currency FROM demo_wallet WHERE member_id = ?").param(child)
                .query(String.class).optional().orElse("AED");
        outbox.publish(family, LiveKind.WALLET_CHANGED, child, null,
                Map.of("balance", MoneyView.of(new Money(balance, currency)).text()));
    }

    /** The child whose wallet a saved payment put pocket money in; null for any other payment. */
    private UUID pocketKid(UUID ledgerTx) {
        return db.sql("""
                SELECT w.member_id FROM demo_wallet_entry e JOIN demo_wallet w ON w.id = e.wallet_id
                WHERE e.ledger_transaction_id = ?
                """).param(ledgerTx).query(UUID.class).optional().orElse(null);
    }

    /**
     * What {@code a} can still pay before a new payment: a card's limit less what is owed on it, or an account's (or
     * cash's) running balance. Null when it can't be told: a card with no limit, or a payment dated before the
     * balance was typed (it is already in that balance).
     */
    private static Money leftIn(Snapshot s, AccountFact a, LocalDate date) {
        String cur = s.currency();
        if (a.isCard()) {
            if (a.limitMinor() == null) {
                return null;
            }
            Bill b = s.bills().get(a.id());
            return new Money(a.limitMinor(), cur).minus(b == null ? Money.zero(cur) : b.owedNow());
        }
        if (a.asOf() == null || date.isBefore(a.asOf())) {
            return null;
        }
        return new Money(a.balanceMinor(), cur);
    }

    /** A plain warning when {@code amount} is more than {@code left} on {@code a}; null when it fits. */
    static String warning(AccountFact a, Money left, Money amount) {
        if (amount.compareTo(left) <= 0) {
            return null;
        }
        Money zero = Money.zero(amount.currency());
        Money over = amount.minus(left.max(zero));
        if (a.isCard()) {
            return "That's " + MoneyView.of(over).text() + " more than the " + MoneyView.of(left.max(zero)).text()
                    + " of credit left on " + a.label() + ". It's recorded, but check the card: it may go over its limit.";
        }
        String where = "CASH".equals(a.kind()) ? "cash at home" : a.label();
        return "That's " + MoneyView.of(over).text() + " more than the " + MoneyView.of(left.max(zero)).text()
                + " the app thinks is in " + where + ". It's recorded. If the money was really there, type the "
                + ("CASH".equals(a.kind()) ? "cash" : "balance") + " again in Money > Accounts.";
    }

    /** Takes back a payment a parent typed in (Money > Add spending, or told in Chat). Only typed-in payments. */
    @Transactional
    public void deletePayment(CurrentMember me, UUID id) {
        requireParent(me);
        UUID kid = pocketKid(id);
        db.sql("UPDATE ledger_transaction SET duplicate_of_id = NULL WHERE duplicate_of_id = ? AND family_id = ?")
                .params(id, me.familyId()).update();
        // Pocket money: the wallet entry goes with it (ON DELETE CASCADE)
        int gone = db.sql("DELETE FROM ledger_transaction WHERE id = ? AND family_id = ? AND source = 'MANUAL'")
                .params(id, me.familyId()).update();
        if (gone == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "That payment isn't there any more");
        }
        if (kid != null) {
            walletChanged(me.familyId(), kid);
        }
    }

    private record Saved(UUID id, UUID memberId, String memberRole, LocalDate occurredOn, String description,
                         String merchant, String category, String direction, long amountMinor, String source,
                         UUID paidFrom, UUID transferTo) {
        boolean move() {
            return transferTo != null;
        }

        boolean fullEdit() {
            return !"DOCUMENT".equals(source);
        }
    }

    private Saved saved(CurrentMember me, UUID id) {
        Saved p = db.sql("""
                SELECT t.id, t.member_id, m.role, t.occurred_on, t.description, t.merchant, t.category, t.direction,
                       t.amount_minor, t.source, t.paid_from_account_id, t.transfer_to_account_id
                FROM ledger_transaction t LEFT JOIN member m ON m.id = t.member_id
                WHERE t.id = ? AND t.family_id = ?
                """).params(id, me.familyId())
                .query((rs, n) -> new Saved(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getLong(9), rs.getString(10), rs.getObject(11, UUID.class),
                        rs.getObject(12, UUID.class)))
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "That payment isn't there any more"));
        if ("CHILD".equals(p.memberRole())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That is a kid's own spending from their pocket money, so they change it");
        }
        return p;
    }

    /** A saved payment, for the edit screen (Money > a payment > Change). */
    @Transactional(readOnly = true)
    public EditablePayment editable(CurrentMember me, UUID id) {
        requireParent(me);
        Saved p = saved(me, id);
        Snapshot s = facts.load(me.familyId());
        return editable(s, p, billPaidText(id));
    }

    private static EditablePayment editable(Snapshot s, Saved p, String billPaid) {
        return new EditablePayment(p.id(), p.move(), p.occurredOn(), MoneyView.of(new Money(p.amountMinor(), s.currency())),
                p.category(), ae.familyfinance.core.budgets.BudgetService.label(p.category()), p.description(), p.merchant(),
                p.paidFrom(), p.transferTo(), ae.familyfinance.core.budgets.BudgetService.source(p.source(), null, false),
                p.fullEdit(), "MANUAL".equals(p.source()), billPaid);
    }

    /**
     * A parent corrects a saved payment: its budget (category), amount, date, shop or what paid it; or a move's amount,
     * date and boxes. Budgets, box balances and card bills are worked out from the payments, so they follow at once.
     * A bill the payment marked paid is matched again from the new details: a payment that no longer pays it makes it
     * due again. A payment read from a statement or receipt keeps the document's amount, date and box.
     */
    @Transactional
    public PaymentView changePayment(CurrentMember me, UUID id, PaymentChange in) {
        requireParent(me);
        Saved p = saved(me, id);
        if ("CREDIT".equals(p.direction())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Money that came back (a refund) can't be changed here");
        }
        Snapshot before = facts.load(me.familyId());
        String cur = before.currency();
        boolean full = p.fullEdit();
        if (!full && (in.amount() != null || in.occurredOn() != null
                || (in.paidFromAccountId() != null && !in.paidFromAccountId().equals(p.paidFrom()))
                || in.transferToAccountId() != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "This one was read from a statement or receipt, so only its budget and shop can change");
        }
        UUID fromId = in.paidFromAccountId() == null ? p.paidFrom() : in.paidFromAccountId();
        if (fromId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "What paid for it? Pick a card, an account or cash");
        }
        AccountFact from = account(before, fromId);
        AccountFact to = null;
        if (p.move()) {
            to = account(before, in.transferToAccountId() == null ? p.transferTo() : in.transferToAccountId());
            if (from.isCard()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Money can't be moved out of a credit card here. Move it from a bank account or cash");
            }
            if (to.id().equals(from.id())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Pick two different places to move money between");
            }
        } else if (in.transferToAccountId() != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A payment can't become a move. Undo it and add the move instead");
        }
        Money amount = in.amount() == null ? new Money(p.amountMinor(), cur) : Amounts.parse(in.amount(), cur, "amount");
        LocalDate today = LocalDate.now(clock);
        LocalDate date = in.occurredOn() == null ? p.occurredOn() : in.occurredOn();
        if (date.isAfter(today)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That date is in the future");
        }
        String category = p.move() ? (to.isCard() ? "CARD_PAYMENT" : "TRANSFER")
                : in.category() == null ? p.category() : in.category().toUpperCase(Locale.ROOT);
        boolean pocket = POCKET_MONEY.equals(p.category());
        if (pocket != POCKET_MONEY.equals(category)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, pocket
                    ? "This is pocket money in a child's wallet. To change what it was, tap Undo and add it again"
                    : "Pocket money is given from the + button, Give pocket money, so it reaches the child's wallet");
        }
        if (!p.move() && !pocket && !CATEGORIES.contains(category)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of: " + String.join(", ", CATEGORIES));
        }
        String merchant = in.merchant() == null ? p.merchant() : in.merchant().isBlank() ? null : in.merchant().trim();
        String description = in.description() == null || in.description().isBlank() ? p.description() : in.description().trim();
        if (p.move() && in.description() == null && (in.transferToAccountId() != null)) {
            description = to.isCard() ? "Card payment, " + to.label() : "Moved to " + to.label();
        }
        boolean boxChanged = !from.id().equals(p.paidFrom())
                || (p.move() && !to.id().equals(p.transferTo()));
        // A box's running balance counts payments recorded after its balance was typed. A payment moved to another
        // box is news to that box, so it counts as recorded now
        db.sql("""
                UPDATE ledger_transaction
                SET occurred_on = ?, description = ?, merchant = ?, category = ?, amount_minor = ?,
                    paid_from_account_id = ?, transfer_to_account_id = ?,
                    duplicate_hash = CASE WHEN source = 'MANUAL' THEN ? ELSE duplicate_hash END,
                    created_at = CASE WHEN ? THEN now() ELSE created_at END
                WHERE id = ? AND family_id = ?
                """).params(date, cut(description, 255), cut(merchant, 160), category, amount.minor(), from.id(),
                        to == null ? null : to.id(), hash(p.memberId() == null ? me.memberId() : p.memberId(), date, amount, description),
                        boxChanged, id, me.familyId())
                .update();
        if (pocket) {
            // The child's wallet gets the new amount too
            db.sql("UPDATE demo_wallet_entry SET amount_minor = ? WHERE ledger_transaction_id = ?")
                    .params(amount.minor(), id).update();
            UUID kid = pocketKid(id);
            if (kid != null) {
                walletChanged(me.familyId(), kid);
            }
        }
        // The bill this paid (if any) is matched again from the new details
        db.sql("DELETE FROM commitment_paid WHERE ledger_transaction_id = ?").param(id).update();
        BillMatch.Match bill = to != null || pocket ? null
                : billPayments.markFrom(me.familyId(), me.memberId(), id, date, amount.minor(), description, merchant);
        Snapshot s = facts.load(me.familyId());
        AccountFact fromAfter = account(s, from.id());
        Money leftAfter = leftIn(s, fromAfter, date);
        // What the box had for it, this payment taken out again
        Money left = leftAfter == null ? null : leftAfter.plus(amount);
        String warning = left == null ? null : warning(fromAfter, left, amount);
        CardBill cardBill = to != null ? (to.isCard() ? bill(s, to) : null) : from.isCard() ? bill(s, from, billWith(s, from, date)) : null;
        String billPaid = bill == null ? null : billPaidText(bill.name(), bill.dueOn());
        return new PaymentView(id, date, description, merchant, category, MoneyView.of(amount), from.id(),
                from.label(), to == null ? null : to.id(), cardBill, left == null ? null : MoneyView.of(left), warning,
                bill == null ? null : bill.commitmentId(), bill == null ? null : bill.dueOn(), billPaid);
    }

    /** The bill a saved payment marked paid, in words; null when it pays none. */
    private String billPaidText(UUID ledgerTx) {
        return db.sql("""
                SELECT c.name, p.due_on FROM commitment_paid p JOIN commitment c ON c.id = p.commitment_id
                WHERE p.ledger_transaction_id = ? LIMIT 1
                """).param(ledgerTx)
                .query((rs, n) -> billPaidText(rs.getString(1), rs.getObject(2, LocalDate.class)))
                .optional().orElse(null);
    }

    private static String billPaidText(String name, LocalDate dueOn) {
        return name + " due " + DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(dueOn)
                + " is marked paid, so the plan won't take it off again.";
    }

    @Transactional(readOnly = true)
    public CardCheck cardCheck(CurrentMember me, UUID accountId, String amountText) {
        requireParent(me);
        Snapshot s = facts.load(me.familyId());
        Money amount = Amounts.parse(amountText, s.currency(), "amount");
        CardCheck check = cardCheck(s, accountId, amount.minor());
        if (check == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "That is not a credit card");
        }
        return check;
    }

    /** The card check for a purchase of {@code amountMinor} today on {@code accountId}; null if it is not a card. */
    public CardCheck cardCheck(Snapshot s, UUID accountId, long amountMinor) {
        AccountFact a = account(s, accountId);
        if (!a.isCard()) {
            return null;
        }
        Bill now = nextBill(s, a);
        Bill with = CardBillEngine.withPurchase(s.card(a), s.cardLines().getOrDefault(a.id(), List.of()), s.today(), amountMinor);
        Projection free = s.engine().freeOn(with.dueOn(), a.id());
        boolean fits = with.bill().compareTo(free.free()) <= 0;
        Money shortBy = with.bill().minus(free.free()).max(Money.zero(s.currency()));
        String line = fits
                ? "This card's bill on " + day(with.dueOn()) + " would be " + MoneyView.of(with.bill()).text() + ", and "
                  + MoneyView.of(free.free()).text() + " is free then."
                : "This card's bill on " + day(with.dueOn()) + " would be " + MoneyView.of(with.bill()).text()
                  + ", and only " + MoneyView.of(free.free().max(Money.zero(s.currency()))).text() + " is free.";
        return new CardCheck(a.id(), a.label(), with.dueOn(), MoneyView.of(now.bill()), MoneyView.of(with.bill()),
                MoneyView.of(free.free()), fits, MoneyView.of(shortBy), line, free.why());
    }

    /** A card and its next bill, for the core's own "card bill due" alerts. */
    public record DueCard(UUID accountId, String label, CardBill bill) {
    }

    public List<DueCard> dueCards(Snapshot s) {
        return s.accounts().stream().filter(AccountFact::isCard).map(a -> new DueCard(a.id(), a.label(), bill(s, a))).toList();
    }

    public static AccountFact account(Snapshot s, UUID id) {
        return s.accounts().stream().filter(a -> a.id().equals(id)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    private AccountView view(Snapshot s, AccountFact a) {
        Bill b = s.bills().get(a.id());
        Money balance = new Money(a.balanceMinor(), s.currency());
        int used = 0;
        if (a.isCard()) {
            balance = b.owedNow();
            used = b.usedPercent();
        }
        Money typed = new Money(a.typedMinor(), s.currency());
        return new AccountView(a.id(), a.kind(), a.label(), a.last4(), a.ownerId(), a.ownerName(), MoneyView.of(balance),
                a.asOf(), true, a.savings(), a.limitMinor() == null ? null : MoneyView.of(new Money(a.limitMinor(), s.currency())),
                used, a.statementDay(), a.dueDay(), a.isCard() ? bill(s, a) : null, MoneyView.of(typed),
                a.isCard() ? null : MoneyView.of(balance.minus(typed)));
    }

    private CardBill bill(Snapshot s, AccountFact card) {
        return bill(s, card, s.bills().get(card.id()));
    }

    /** The coming statement's bill, even while a closed one still waits to be paid. */
    private static Bill nextBill(Snapshot s, AccountFact card) {
        return CardBillEngine.forecast(s.card(card), s.cardLines().getOrDefault(card.id(), List.of()), s.today());
    }

    /** The bill that a purchase on {@code date} is part of. */
    private static Bill billWith(Snapshot s, AccountFact card, LocalDate date) {
        Bill toPay = s.bills().get(card.id());
        return date.isAfter(toPay.statementOn()) ? nextBill(s, card) : toPay;
    }

    private static CardBill bill(Snapshot s, AccountFact card, Bill b) {
        Projection free = s.engine().freeOn(b.dueOn(), card.id());
        boolean ok = b.bill().compareTo(free.free()) <= 0;
        return new CardBill(b.statementOn(), b.dueOn(), MoneyView.of(b.bill()), MoneyView.of(free.free()), ok,
                MoneyView.of(b.bill().minus(free.free()).max(Money.zero(s.currency()))), free.why());
    }

    private static void requireParent(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see the family's accounts");
        }
    }

    private static String day(LocalDate d) {
        return d.getDayOfMonth() + " " + d.getMonth().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH);
    }

    private static String label(String label, String kind) {
        if (label != null && !label.isBlank()) {
            return cut(label.trim(), 80);
        }
        return switch (kind) {
            case "CREDIT_CARD" -> "Credit card";
            case "CASH" -> "Cash at home";
            default -> "Bank account";
        };
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    /** Same person, same day, same amount, same words = probably typed twice (week 3 flags these). */
    private static String hash(UUID member, LocalDate date, Money amount, String description) {
        String key = "payment|" + member + "|" + date + "|" + amount.minor() + "|"
                + description.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
