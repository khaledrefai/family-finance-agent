"""Bookkeeper agent, parent payments said in words: "I bought groceries with 400 aed" is saved as a payment.

A parent types a payment in Chat the way they would say it: "groceries 400 dirhams", "taxi to the airport 85 on
Sara's card", "hotel in Ras Al Khaimah 1,450 yesterday". This reads it with plain rules (no LLM, so it is
predictable and testable) into the same payment Money > Add spending saves (POST /api/payments):

  * the amount stays as the parent typed it ("1,450", "85.50"); the core turns it into fils;
  * the kind of thing (groceries, eating out, transport ...) is guessed from the words;
  * what paid for it: cash, a card or account named in the words ("visa", "Sara's card", "ENBD", "7710"),
    otherwise the parent's own credit card, as on the Add spending form. The reply says which, and the app shows
    an Undo button, so a wrong guess is one tap to take back.

A move between the family's own boxes is said the same way: "took 500 cash out of ENBD", "moved 2,000 from ENBD
to ADCB savings", "paid the Visa bill 3,000 from ENBD". It is saved as a transfer (cash at home goes up, the bank
goes down), which the core never counts as spending.

The parent said it happened, so it is recorded straight away, like the Add spending form (not a draft). The reply
only repeats the core's own figures: the saved amount and this month's budget line for that kind of thing.
"""

import re
from dataclasses import dataclass, field
from datetime import date, timedelta

from .core_client import Account, CoreClient, CoreError, Me, Member, NewPayment, Payment, Role
from .currency import SIGNS, WORDS

_CURRENCY = WORDS
# "400", "1,450", "85.50", with or without a currency word: "AED 400", "400aed", "400 dirhams"
_AMOUNT = re.compile(rf"(?<![\w.,])(\d{{1,3}}(?:,\d{{3}})+|\d{{1,6}})(\.\d{{1,2}})?(?![\d,]\d)\s*(?:{_CURRENCY}\b)?", re.I)
_CURRENCY_WORD = re.compile(rf"\b{_CURRENCY}\b|{SIGNS}", re.I)

# Words that say this already happened and was paid for
_PAID = re.compile(r"\b(bought|buy|paid|pay|spent|spend|cost|costs|got|ordered|filled|topped up|recharged)\b", re.I)
# Not a payment: a question, money coming in, a what-if, or a rule
_QUESTION = re.compile(r"\?|\b(can we|can i|could we|should we|should i|afford|how much|how many|what|where|why|"
                       r"which|if we|is it|are we|do we|did we)\b", re.I)
_INCOME = re.compile(r"\b(bonus|salary|income|got paid|earned|earn|commission|raise|refund|refunded|cashback|"
                     r"received|gift from)\b", re.I)
_WHAT_IF = re.compile(r"%|\b(a month at|per month for|for \d+ years|years?)\b", re.I)
# Not yet spent: a plan, a budget, a limit or a wish ("plan groceries under 400", "budget 2,000 for food")
_NOT_YET = re.compile(r"\b(plan|planning|budget|limit|under|up to|max|maximum|want|wants|need|needs|going to|will|"
                      r"next|tomorrow|save|saving|goal|over|every|each|a month|per month|monthly|weekly|allow|only)\b",
                      re.I)

# The core's payment categories (AccountService.CATEGORIES). Checked in order; first match wins.
_CATEGORY_WORDS: list[tuple[str, tuple[str, ...]]] = [
    # Paying back money owed: no monthly budget counts it (core category DEBT)
    ("DEBT", ("debt", "paid back", "pay back", "paying back", "owed him", "owed her", "owed them", "repaid", "repay")),
    # Giving: no monthly budget counts it (core category CHARITY)
    ("CHARITY", ("charity", "charities", "donation", "donations", "donate", "donated", "zakat", "zakah", "sadaqah",
                 "sadaqa", "sadaka", "red crescent", "dar al ber", "beit al khair", "dubai cares", "mosque",
                 "orphan", "orphans", "iftar meals", "fitrah", "fitra")),
    # A parent's own spending money (core category PARENTS_POCKET, the "Parents' pocket money" budget)
    ("PARENTS_POCKET", ("my pocket money", "our pocket money", "my own pocket money", "my allowance",
                        "parents' pocket money", "parents pocket money", "for myself", "for my self", "treat myself",
                        "treated myself", "personal spending", "my personal", "my own money")),
    ("HOTEL", ("hotel", "resort", "airbnb", "staycation", "chalet")),
    ("GROCERIES", ("grocery", "groceries", "supermarket", "carrefour", "lulu", "spinneys", "waitrose", "union coop",
                   "coop", "choithrams", "vegetables", "fruit", "milk", "bread", "meat", "chicken", "rice",
                   "kibsons", "instashop", "food shopping")),
    ("EATING_OUT", ("restaurant", "dinner out", "lunch", "breakfast", "brunch", "cafe", "coffee", "karak",
                    "shawarma", "pizza", "burger", "talabat", "deliveroo", "noon food", "takeaway", "take away",
                    "starbucks", "mcdonald", "kfc", "sushi", "dinner")),
    ("TRANSPORT", ("taxi", "careem", "uber", "metro", "nol", "bus", "tram", "petrol", "fuel", "diesel", "adnoc",
                   "enoc", "eppco", "salik", "parking", "car wash", "flight", "airport")),
    ("ENTERTAINMENT", ("cinema", "movie", "movies", "vox", "theme park", "park", "tickets", "ticket", "bowling",
                       "trampoline", "play area", "playground", "concert", "museum", "zoo", "aquarium", "netflix",
                       "game", "games", "outing")),
    ("HEALTH", ("pharmacy", "doctor", "clinic", "hospital", "medicine", "dentist", "dental", "aster", "boots",
                "life pharmacy", "vitamins", "optician", "glasses")),
    ("HOME", ("furniture", "ikea", "home centre", "ace", "cleaning", "repair", "plumber", "electrician",
              "maintenance", "laundry", "dry cleaning", "maid", "detergent", "curtains", "dewa", "du ", "etisalat")),
    ("SHOPPING", ("clothes", "shoes", "shirt", "dress", "abaya", "kandura", "mall", "amazon", "noon", "shopping",
                  "gift", "present", "toys", "toy", "uniform", "books", "stationery", "phone", "laptop", "watch",
                  "perfume", "bag")),
]

_LABELS = {"GROCERIES": "Groceries", "EATING_OUT": "Eating out", "ENTERTAINMENT": "Entertainment",
           "TRANSPORT": "Transport", "SHOPPING": "Shopping", "HOTEL": "Hotel", "HEALTH": "Health", "HOME": "Home",
           "PARENTS_POCKET": "Parents' pocket money",
           "CHARITY": "Charity", "DEBT": "Paying off a debt", "POCKET_MONEY": "Pocket money", "OTHER": "Other"}

_FILLER = {
    "i", "we", "i've", "ive", "we've", "just", "spent", "spend", "paid", "pay", "bought", "buy", "got", "had",
    "ordered", "cost", "costs", "a", "an", "the", "some", "on", "for", "of", "my", "our", "me", "it", "was", "were",
    "today", "yesterday", "this", "morning", "afternoon", "evening", "with", "using", "by", "in", "total", "worth",
    "and", "last", "night",
}
_PAYMENT_WORDS = {"cash", "card", "credit", "debit", "visa", "mastercard", "amex", "account", "bank"}
_DAYS = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]
_SPLIT = re.compile(r",\s+|;|\bthen\b|\balso\b|\bplus\b|\band\b", re.I)


@dataclass
class Spoken:
    """One payment read from the parent's words. `amount` is the text they typed, without thousands commas."""
    amount: str
    description: str
    category: str
    merchant: str | None = None


@dataclass
class Recorded:
    """What the Bookkeeper saved: the reply in words and the saved payments, so the app can offer Undo."""
    reply: str
    payments: list[Payment] = field(default_factory=list)


def guess_category(text: str) -> str:
    lowered = f" {text.lower()} "
    for category, words in _CATEGORY_WORDS:
        if any(re.search(rf"\b{re.escape(w.strip())}(?:e?s)?\b", lowered) for w in words):
            return category
    return "OTHER"


def amounts_in(text: str) -> list[str]:
    return [(whole + (cents or "")).replace(",", "") for whole, cents in _AMOUNT.findall(text)]


# Money moved between the family's own boxes, not spent: cash out of the bank, a card bill paid, money moved.
# A move word on its own ("moved", "transfer", "withdrew", "ATM") is enough; a common word like "took" or "got"
# also needs a word for one of the boxes ("took 500 from the bank", "got 300 cash out").
_MOVE = re.compile(r"\b(withdr\w*|moved?|moving|transfer\w*|deposit\w*|atm|cash out|topped up (?:the )?cash|"
                   r"(?:card|visa|mastercard|amex) bill|paid off (?:the |my |our )?\w+)\b", re.I)
_MOVE_COMMON = re.compile(r"\b(took|take|taken|get|got|put|pulled|pull)\b", re.I)
_BOX_WORD = re.compile(r"\b(cash|bank|account|savings|current)\b", re.I)
_MOVE_NOT_YET = re.compile(r"\b(plan|planning|going to|will|tomorrow|next|should|every|each|a month|per month|"
                           r"monthly|weekly)\b", re.I)


def is_move(message: str) -> bool:
    """A parent saying money went from one of their boxes to another: "took 500 cash out of ENBD"."""
    moving = bool(_MOVE.search(message)) or (bool(_MOVE_COMMON.search(message)) and bool(_BOX_WORD.search(message))
                                             and bool(re.search(r"\b(from|out of|out|into|in|to)\b", message, re.I)))
    return (bool(amounts_in(message)) and moving
            and not any(p.search(message) for p in (_QUESTION, _WHAT_IF, _MOVE_NOT_YET, _INCOME)))


# Pocket money a parent gave a child: "gave Layla 50 pocket money", "Adam's allowance 30 cash". Not a plan
# ("Layla's weekly pocket money should be 60") or a question.
_POCKET = re.compile(r"\b(pocket[ -]?money|allowance)\b", re.I)
_GAVE = re.compile(r"\b(gave|give|given|giving|paid|pay|handed|sent|send|put|topped up)\b", re.I)
# The parent's own pocket money ("paid 40 for a haircut from my pocket money") is spending, not money for a child
_OWN_POCKET = re.compile(r"\b(my|our|own|parents'?)\s+(own\s+)?(pocket[ -]?money|allowance)\b", re.I)
_POCKET_NOT_YET = re.compile(r"\b(plan|planning|going to|will|tomorrow|next|should|set|change|raise|lower|budget|"
                             r"every|each|per week|a week|per month|a month)\b", re.I)


def is_pocket_money(message: str) -> bool:
    """A parent saying they gave a child pocket money, with an amount."""
    return (bool(amounts_in(message)) and bool(_POCKET.search(message)) and bool(_GAVE.search(message))
            and not any(p.search(message) for p in (_QUESTION, _WHAT_IF, _POCKET_NOT_YET, _OWN_POCKET)))


def kid_named(message: str, kids: list[Member]) -> Member | None:
    """The one child the words name ("Layla", "layla's"); the only child when the family has one."""
    text = message.lower()
    named = [k for k in kids if re.search(rf"\b{re.escape(k.displayName.lower())}(?:'s)?\b", text)]
    if len(named) == 1:
        return named[0]
    return kids[0] if len(kids) == 1 and not named else None


def pocket_from(message: str, accounts: list[Account], me: Me) -> Account | None:
    """What the pocket money was paid from: the box the words name, else cash at home, else the parent's bank."""
    named = _named(message, accounts)
    if named is not None:
        return named
    cash = next((a for a in accounts if a.kind == "CASH"), None)
    return cash or _own_bank(accounts, me) or accounts[0]


def record_pocket_money(core: CoreClient, me: Me, message: str, today: date, accounts: list[Account]) -> Recorded:
    """Gives a child pocket money: out of the parent's box, into the child's wallet, counted once."""
    kids = [m for m in core.members() if m.role is Role.CHILD]
    if not kids:
        return Recorded("There are no kids in the family yet. Add a child in Family first.")
    kid = kid_named(message, kids)
    if kid is None:
        names = " or ".join(k.displayName for k in kids)
        return Recorded(f"Who was the pocket money for, {names}? Say it like \"gave {kids[0].displayName} "
                        "50 pocket money cash\".")
    numbers = {w for a in accounts for w in _label_words(a) if w.isdigit()}
    cleaned = message
    for number in numbers:
        cleaned = re.sub(rf"(?:···|\.\.\.)?\b{number}\b", " ", cleaned)
    amounts = amounts_in(cleaned)
    if not amounts:
        return Recorded(f"How much did you give {kid.displayName}? Say it like \"gave {kid.displayName} 50 "
                        "pocket money\".")
    account = pocket_from(message, accounts, me)
    named = _named(message, accounts) is not None
    saved = core.pay(NewPayment(amount=max(amounts, key=float), description=f"Pocket money for {kid.displayName}",
                                category="POCKET_MONEY", paidFromAccountId=account.id, occurredOn=when(message, today),
                                forMemberId=kid.id))
    where = "cash at home" if account.kind == "CASH" else _account_text(account)
    lines = [f"Gave {kid.displayName} {saved.amount.text} pocket money from {where}, "
             f"{_day_text(saved.occurredOn, today)}. It's in {kid.displayName}'s wallet now.",
             f"It counts once, as it leaves {where}. What {kid.displayName} buys with it is their own "
             "spending, so no family budget counts it again."]
    if saved.warning:
        lines.append(saved.warning)
    if not named:
        lines.append(f"I took it from {where}. Paid another way? Tap Undo and tell me again, "
                     f"like \"gave {kid.displayName} {saved.amount.text.split()[-1]} pocket money from the bank\".")
    return Recorded("\n".join(lines), [saved])


def is_payment(message: str) -> bool:
    """A parent saying something they already paid for, with a price: "groceries 400", "I bought ... with 400 aed".

    A question, money coming in, a what-if or a sentence with no clue that money went out is not a payment.
    A move between their own boxes ("took 500 cash out of ENBD") is handled by is_move, not here."""
    if is_pocket_money(message):
        return True
    if is_move(message):
        return False
    if not amounts_in(message) or any(p.search(message) for p in (_QUESTION, _INCOME, _WHAT_IF, _NOT_YET)):
        return False
    return bool(_PAID.search(message) or guess_category(message) != "OTHER")


def when(message: str, today: date) -> date | None:
    lowered = message.lower()
    if "yesterday" in lowered or "last night" in lowered:
        return today - timedelta(days=1)
    for i, day in enumerate(_DAYS):
        if re.search(rf"\b(?:on|last) {day}\b", lowered):
            return today - timedelta(days=(today.weekday() - i) % 7 or 7)  # "on Monday" said on a Monday: last week
    return None


def _merchant(chunk: str) -> str | None:
    m = re.search(r"\b(?:at|from)\s+(?:the\s+)?([a-z][\w'&-]*(?:\s+[a-z][\w'&-]*){0,3})", chunk, re.I)
    if not m:
        return None
    words: list[str] = []
    for w in m.group(1).split():  # "at Carrefour on Sara's card": the shop ends where the payment words start
        if w.lower() in _FILLER | _PAYMENT_WORDS or w.lower() in _DAYS or w.lower().endswith("'s"):
            break
        words.append(w)
    return " ".join(w if w.isupper() or len(w) <= 1 else w[:1].upper() + w[1:] for w in words) or None


def _describe(chunk: str, account_words: set[str]) -> str:
    text = _AMOUNT.sub(" ", chunk)
    text = _CURRENCY_WORD.sub(" ", text)
    text = re.sub(r"\b(?:from|on|with|using|by)\s+(?:my|our|the)?\s*(?:\w+'s\s+)?(?:\w+\s+)?(?:card|account|cash)\b",
                  " ", text, flags=re.I)
    skip = _FILLER | _PAYMENT_WORDS | account_words | set(_DAYS)
    words = [w for w in re.findall(r"[\w'’&-]+", text) if w.lower() not in skip and not w.isdigit()]
    description = " ".join(words).strip()
    return description[:1].upper() + description[1:] if description else ""


def read_payments(message: str, account_words: set[str] | None = None) -> list[Spoken]:
    """'groceries 400 and taxi 35' -> two payments; 'I bought groceries with 400 aed' -> one."""
    account_words = account_words or set()
    for number in (w for w in account_words if w.isdigit()):  # "on the Visa 7710": 7710 is the card, not a price
        message = re.sub(rf"(?:···|\.\.\.)?\b{number}\b", " ", message)
    chunks = [c for c in _SPLIT.split(message) if c and c.strip()]
    # Split only when every part has its own price; "milk and bread 45" is one payment
    if len(chunks) < 2 or any(not amounts_in(c) for c in chunks):
        chunks = [message]
    found: list[Spoken] = []
    for chunk in chunks:
        amounts = amounts_in(chunk)
        if not amounts:
            continue
        amount = max(amounts, key=float)  # one price per payment; the larger number is the price
        description = _describe(chunk, account_words)
        category = guess_category(chunk)
        merchant = _merchant(chunk)
        if re.fullmatch(r"(?:at|from)\s+.*", description, re.I) or not description:
            # "Paid 230 at Carrefour": say what it was, then where
            description = f"{_LABELS[category]} at {merchant}" if merchant else _LABELS[category]
        found.append(Spoken(
            amount=amount,
            description=description[:120],
            category=category,
            merchant=merchant,
        ))
    return found


def _label_words(account: Account) -> set[str]:
    words = set(re.findall(r"[a-z]+", account.label.lower().replace("'s", ""))) - {"current", "savings", "at", "home"}
    return words | ({account.last4} if account.last4 else set())


def paid_from(message: str, accounts: list[Account], me: Me) -> tuple[Account | None, bool]:
    """The account the words name, or the parent's own credit card. The bool says it was a guess."""
    if not accounts:
        return None, True
    text = message.lower()
    if re.search(r"\bcash\b", text):
        cash = [a for a in accounts if a.kind == "CASH"]
        if cash:
            return cash[0], False
    named = [a for a in accounts if any(re.search(rf"\b{re.escape(w)}\b", text) for w in _label_words(a))]
    if len(named) == 1:
        return named[0], False
    # "Sara's card", "Omar's account": the card (or account) of that parent
    for a in accounts:
        if a.ownerName and re.search(rf"\b{re.escape(a.ownerName.lower())}'?s?\s+(?:credit\s+)?(card|account)\b", text):
            wanted = "CREDIT_CARD" if "card" in text else "BANK"
            mine = [b for b in accounts if b.ownerId == a.ownerId and b.kind == wanted]
            if mine:
                return mine[0], False
    if re.search(r"\b(my|our)\s+(?:bank\s+)?account\b|\bdebit\b", text):
        banks = [a for a in accounts if a.kind == "BANK" and a.ownerId == me.memberId] or \
                [a for a in accounts if a.kind == "BANK"]
        if banks:
            return banks[0], False
    cards = [a for a in accounts if a.kind == "CREDIT_CARD"]
    own = [a for a in cards if a.ownerId == me.memberId]
    return (own or cards or accounts)[0], True


def _account_text(account: Account) -> str:
    return f"{account.label} ···{account.last4}" if account.last4 and account.last4 not in account.label else account.label


def _kind(p: Payment) -> str:
    """", eating out" after "Dinner at Zaatar w Zeit"; nothing after "Groceries", which already says it."""
    label = _LABELS.get(p.category, p.category.title())
    return "" if p.description.lower().startswith(label.lower()) else f" ({label.lower()})"


def _day_text(day: date, today: date) -> str:
    if day == today:
        return "today"
    if day == today - timedelta(days=1):
        return "yesterday"
    return day.strftime("%a %d %b").replace(" 0", " ")


def _named(part: str, accounts: list[Account]) -> Account | None:
    """The one account a piece of the parent's words names: "cash", "ENBD", "the Visa", "7710", "Sara's card"."""
    text = part.lower()
    if re.search(r"\bcash\b", text):
        cash = [a for a in accounts if a.kind == "CASH"]
        if cash:
            return cash[0]
    if re.search(r"\bsavings?\b", text):
        saving = [a for a in accounts if a.kind == "BANK" and "saving" in a.label.lower()]
        if len(saving) == 1:
            return saving[0]
    named = [a for a in accounts if any(re.search(rf"\b{re.escape(w)}\b", text) for w in _label_words(a))]
    if len(named) == 1:
        return named[0]
    for a in accounts:
        if a.ownerName and re.search(rf"\b{re.escape(a.ownerName.lower())}'?s?\s+(?:credit\s+)?(card|account)\b", text):
            wanted = "CREDIT_CARD" if re.search(r"\bcard\b", text) else "BANK"
            mine = [b for b in accounts if b.ownerId == a.ownerId and b.kind == wanted]
            if mine:
                return mine[0]
    if re.search(r"\b(bank|account|current|atm)\b", text):   # "from the bank": the current account
        banks = [a for a in accounts if a.kind == "BANK" and "saving" not in a.label.lower()]
        if len(banks) == 1:
            return banks[0]
    return None


def _own_bank(accounts: list[Account], me: Me) -> Account | None:
    """The parent's own current account (not savings), else the family's."""
    banks = [a for a in accounts if a.kind == "BANK" and "saving" not in a.label.lower()]
    return next((a for a in banks if a.ownerId == me.memberId), banks[0] if banks else None)


def move_between(message: str, accounts: list[Account], me: Me) -> tuple[Account | None, Account | None]:
    """Where the money came from and where it went. "From X" / "out of X" names where it came from; "to X" /
    "into X" / "on X" where it went. Cash out of the bank goes to cash at home, and a card bill is paid from the
    parent's own current account, unless the words name others."""
    text = message.lower()
    source = re.search(r"\b(?:from|out of)\s+(.+?)(?=\s+(?:to|into|onto|in)\b|[,.;]|$)", text)
    target = re.search(r"\b(?:to|into|onto|in)\s+(?:the\s+|my\s+|our\s+)?(.+?)(?=\s+(?:from|out of)\b|[,.;]|$)", text)
    came = _named(source.group(1), accounts) if source else None
    went = _named(target.group(1), accounts) if target else None
    if went is None and re.search(r"\b(?:card|visa|mastercard|amex) bill|\bpaid off\b", text):
        rest = text.replace(source.group(0), " ") if source else text
        went = next((a for a in accounts if a.kind == "CREDIT_CARD" and a is _named(rest, accounts)), None)
        if went is None:
            cards = [a for a in accounts if a.kind == "CREDIT_CARD"]
            went = next((a for a in cards if a.ownerId == me.memberId), cards[0] if len(cards) == 1 else None)
    if went is None and re.search(r"\b(withdr\w*|took|taken|take|atm|cash out|got|get|pulled|pull)\b", text):
        went = next((a for a in accounts if a.kind == "CASH"), None)
    if came is None and source is None:
        rest = text.replace(target.group(0), " ") if target else text
        named = _named(rest, accounts)
        came = named if named is not None and named is not went and named.kind != "CREDIT_CARD" else None
    if came is None and went is not None and went.kind != "BANK" or came is None and went is not None and \
            "saving" in went.label.lower():
        came = _own_bank(accounts, me)
    return came, went


def wants_cash(message: str) -> bool:
    """The move goes into cash: "to cash", "withdrew", "ATM", "took 500 cash out"."""
    text = message.lower()
    return bool(re.search(r"\b(?:to|into)\s+(?:the\s+|my\s+|our\s+)?cash\b|\bwithdr\w*|\batm\b|\bcash out\b|"
                          r"\b(?:took|take|taken|got|get|pulled|pull)\b.*\bcash\b", text))


def record_move(core: CoreClient, me: Me, message: str, today: date, accounts: list[Account]) -> Recorded:
    """Moves money between two of the family's boxes and says so; it is never counted as spending."""
    if not any(a.kind == "CASH" for a in accounts) and wants_cash(message):
        accounts = [*accounts, core.cash_box()]   # no cash box yet (set up with no cash on hand): make an empty one
    came, went = move_between(message, accounts, me)
    if came is None or went is None or came.id == went.id:
        return Recorded("Where did the money go from, and to? Say it like \"moved 500 from ENBD to cash\" "
                        "or \"paid the Visa bill 3,000 from ENBD\".")
    if came.kind == "CREDIT_CARD":
        return Recorded(f"I can only move money out of a bank account or cash, not out of {came.label}.")
    words = {w for a in accounts for w in _label_words(a) if w.isdigit()}
    cleaned = message
    for number in words:
        cleaned = re.sub(rf"(?:···|\.\.\.)?\b{number}\b", " ", cleaned)
    amounts = amounts_in(cleaned)
    if not amounts:
        return Recorded("How much was it? Say it with the amount, like \"moved 500 from ENBD to cash\".")
    amount = max(amounts, key=float)
    day = when(message, today)
    card = went.kind == "CREDIT_CARD"
    saved = core.pay(NewPayment(amount=amount, description=f"Card payment, {went.label}" if card
                                else f"Moved to {went.label}", paidFromAccountId=came.id, occurredOn=day,
                                transferToAccountId=went.id))
    lines = [f"Moved {saved.amount.text} from {_account_text(came)} to {_account_text(went)}, "
             f"{_day_text(saved.occurredOn, today)}.",
             "It's a move between your own money, so it doesn't count as spending."
             + (" The card's bill is that much smaller." if card else "")]
    if saved.warning:
        lines.append(saved.warning)
    return Recorded("\n".join(lines), [saved])


def record(core: CoreClient, me: Me, message: str, today: date) -> Recorded:
    """Saves the payments in the parent's words and says what was saved, in the core's own figures."""
    accounts = core.accounts()
    if not accounts:
        return Recorded("I can't record it yet: add a card, an account or cash first in Money, Accounts. "
                        "Then tell me again.")
    if is_pocket_money(message):
        return record_pocket_money(core, me, message, today, accounts)
    if is_move(message):
        return record_move(core, me, message, today, accounts)
    account, guessed = paid_from(message, accounts, me)
    words = set().union(*(_label_words(a) for a in accounts)) | {(a.ownerName or "").lower() for a in accounts}
    spoken = read_payments(message, words - {""})
    if not spoken:
        return Recorded("How much was it? Say it with the price, like \"groceries 400 dirhams\".")
    day = when(message, today)
    saved: list[Payment] = []
    try:
        for s in spoken:
            saved.append(core.pay(NewPayment(amount=s.amount, description=s.description, merchant=s.merchant,
                                             category=s.category, paidFromAccountId=account.id, occurredOn=day)))
    except CoreError as e:
        done = f" I saved {len(saved)} of them first." if saved else ""
        return Recorded(f"I couldn't record that. {e.detail}.{done}", saved)

    lines = [f"Recorded: {p.amount.text} for {p.description}{_kind(p)}, paid from {_account_text(account)}, "
             f"{_day_text(p.occurredOn, today)}." for p in saved]
    lines += _budget_lines(core, {p.category for p in saved})
    lines += [p.warning for p in saved if p.warning]
    lines += [p.billPaid for p in saved if p.billPaid]
    if guessed:
        lines.append(f"I put it on {account.label}. Paid another way? Tap Undo and tell me again, "
                     f"like \"{spoken[0].description.lower()} {spoken[0].amount} cash\".")
    return Recorded("\n".join(lines), saved)


def _budget_lines(core: CoreClient, categories: set[str]) -> list[str]:
    """Which budget each kind of thing just paid comes out of, and what is left in it, as the core worked it out.
    A kind no monthly budget covers says so, so the parent knows where it went."""
    try:
        budgets = core.budgets()
    except CoreError:
        return []
    out = []
    for category in sorted(categories):
        line = next((b for b in budgets.lines if b.category == category), None)
        if line is None:
            out.append(f"No monthly budget counts {_LABELS.get(category, category.title()).lower()}. "
                       "Tap Change it below to put it in one.")
        elif line.state == "OVER":
            over = f"now {line.over.text} over its {line.limit.text}" if line.over else "now over its budget"
            out.append(f"It comes out of the {line.label} budget, {over}.")
        else:
            pace = " At this pace it will go over." if line.state == "HEADING_OVER" else ""
            left = (f"{line.left.text} left of {line.limit.text}" if line.left
                    else f"{line.spent.text} spent of {line.limit.text}")
            out.append(f"It comes out of the {line.label} budget: {left} this month.{pace}")
    return out
