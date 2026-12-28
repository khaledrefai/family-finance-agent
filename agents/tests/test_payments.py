"""A parent tells Chat what they paid ("I bought groceries with 400 aed") and it is recorded as a payment."""

from datetime import date

import pytest
from fastapi.testclient import TestClient

from app import payments
from app.core_client import Account, Me
from app.main import app

from .conftest import ACCOUNTS, MEMBERS, OMAR, SARA
from .test_agent_loop import ScriptedClaude, llm_on, text, tool_use

AUTH = {"Authorization": "Bearer x"}
TODAY = date(2026, 10, 23)
VISA, MASTERCARD, CASH, ENBD = (ACCOUNTS[2]["id"], ACCOUNTS[3]["id"], ACCOUNTS[4]["id"], ACCOUNTS[0]["id"])


def as_parent(core, name="Omar"):
    core.who = next(m for m in MEMBERS if m["displayName"] == name)


@pytest.mark.parametrize("message, expected", [
    ("I bought groceries with 400 aed", [("400", "Groceries", "GROCERIES")]),
    ("groceries 400 dirhams", [("400", "Groceries", "GROCERIES")]),
    ("taxi to the airport 85 dirhams", [("85", "Taxi to airport", "TRANSPORT")]),
    ("hotel in Ras Al Khaimah 1,450 for the weekend", [("1450", "Hotel Ras Al Khaimah weekend", "HOTEL")]),
    ("Paid 230 at Carrefour on Sara's card yesterday", [("230", "Groceries at Carrefour", "GROCERIES")]),
    ("dinner at Zaatar w Zeit 180 and taxi 40", [("180", "Dinner at Zaatar w Zeit", "EATING_OUT"),
                                                 ("40", "Taxi", "TRANSPORT")]),
    ("milk and bread 45", [("45", "Milk bread", "GROCERIES")]),
    ("I spent 75.50 on cinema tickets cash", [("75.50", "Cinema tickets", "ENTERTAINMENT")]),
    ("fuel 150 on the visa 7710", [("150", "Fuel", "TRANSPORT")]),
])
def test_reads_payments_in_a_parents_words(message, expected):
    found = payments.read_payments(message, {"visa", "sara", "mastercard", "7710", "omar"})
    assert [(p.amount, p.description, p.category) for p in found] == expected


@pytest.mark.parametrize("message", [
    "Anything over AED 100 needs me",
    "I got a AED 5,000 bonus",
    "Can we afford a AED 1,200 weekend away?",
    "Plan the groceries under AED 400",
    "AED 1,000 a month at 6% for 15 years",
    "Layla: snacks up to AED 50 a month",
    "We want to save 2,000 for the trip",
    "Where did Layla's money go this month?",
])
def test_questions_rules_income_and_plans_are_not_payments(message):
    assert not payments.is_payment(message)


def _me(member_id: str) -> Me:
    return Me(memberId=member_id, displayName="x", role="PARENT", ageBand="ADULT",
              familyId="00000000-0000-0000-0000-00000000f001", familyName="f", currency="AED")


@pytest.mark.parametrize("message, who, account, guessed", [
    ("groceries 400", OMAR, VISA, True),                    # nothing said: the parent's own card
    ("groceries 400", SARA, MASTERCARD, True),
    ("groceries 400 cash", OMAR, CASH, False),
    ("groceries 400 on the mastercard", OMAR, MASTERCARD, False),
    ("taxi 40 on Sara's card", OMAR, MASTERCARD, False),
    ("pharmacy 60 from my account", OMAR, ENBD, False),
    ("fuel 150 on 7710", SARA, VISA, False),
])
def test_what_paid_for_it(message, who, account, guessed):
    found, was_guess = payments.paid_from(message, [Account.model_validate(a) for a in ACCOUNTS], _me(who))
    assert (str(found.id), was_guess) == (account, guessed)


def test_with_the_ai_off_a_parent_records_groceries_and_gets_undo(fake_core):
    as_parent(fake_core)
    res = TestClient(app).post("/chat", json={"message": "I bought groceries with 400 aed"}, headers=AUTH).json()

    assert fake_core.payments == [{"amount": "400", "description": "Groceries", "category": "GROCERIES",
                                   "paidFromAccountId": VISA}]
    assert res["reply"].startswith("Recorded: AED 400 for Groceries, paid from Omar's Visa ···7710, today.")
    assert "It comes out of the Groceries budget:" in res["reply"]   # the core's budget line, not a sum of ours
    assert "left of" in res["reply"]
    assert "Tap Undo" in res["reply"]                           # the card was a guess, so it says how to change it
    recorded = [s for s in res["steps"] if s["tool"] == "record_payment"]
    assert recorded and recorded[0]["refs"] == ["22222222-2222-2222-2222-000000000001"]


def test_the_core_warning_for_more_than_the_account_has_is_said(fake_core):
    as_parent(fake_core, "Sara")
    fake_core.payment_warning = "That's AED 15 more than the AED 70 the app thinks is in cash at home. It's recorded."
    res = TestClient(app).post("/chat", json={"message": "taxi to the airport 85 dirhams cash"}, headers=AUTH).json()
    assert "AED 15 more than the AED 70" in res["reply"]          # the core's words, not a sum of ours


def test_a_named_card_is_not_called_a_guess(fake_core):
    as_parent(fake_core, "Sara")
    res = TestClient(app).post("/chat", json={"message": "taxi to the airport 85 dirhams cash"}, headers=AUTH).json()
    assert fake_core.payments[0]["paidFromAccountId"] == CASH
    assert "Undo" not in res["reply"]


def test_a_child_saying_what_they_bought_still_logs_their_own_spending(fake_core):
    TestClient(app).post("/chat", json={"message": "12 dirhams shawarma"}, headers=AUTH)
    assert fake_core.payments == [] and len(fake_core.posted) == 1


def test_no_accounts_yet_says_where_to_add_one(fake_core):
    as_parent(fake_core)
    fake_core.accounts = []
    res = TestClient(app).post("/chat", json={"message": "groceries 400"}, headers=AUTH).json()
    assert "Money, Accounts" in res["reply"] and fake_core.payments == []


def test_claude_records_a_payment_with_the_tool_and_the_step_carries_undo(monkeypatch, fake_core):
    as_parent(fake_core)
    fake = ScriptedClaude(
        [tool_use("t1", "record_payment", "I bought groceries with 400 aed")],
        [text("Recorded AED 400 for groceries on Omar's Visa. Tap Undo if that's wrong.")],
    )
    llm_on(monkeypatch, fake)
    res = TestClient(app).post("/chat", json={"message": "I bought groceries with 400 aed"}, headers=AUTH).json()

    assert res["planned"] is True
    assert len(fake_core.payments) == 1
    step = res["steps"][0]
    assert (step["tool"], step["changes"], step["refs"]) == ("record_payment", True,
                                                             ["22222222-2222-2222-2222-000000000001"])


def test_a_child_cannot_use_the_record_payment_tool(monkeypatch, fake_core):
    fake = ScriptedClaude([tool_use("t1", "record_payment", "groceries 400")], [text("I can't do that.")])
    llm_on(monkeypatch, fake)
    TestClient(app).post("/chat", json={"message": "groceries 400"}, headers=AUTH)
    assert fake_core.payments == []


ADCB = ACCOUNTS[1]["id"]


@pytest.mark.parametrize("message, who, came, went", [
    ("took 500 cash out of ENBD", OMAR, ENBD, CASH),
    ("withdrew 500", OMAR, ENBD, CASH),                                # cash out of my own current account
    ("moved 2,000 from ENBD to ADCB savings", OMAR, ENBD, ADCB),
    ("moved 300 from cash to ENBD", SARA, CASH, ENBD),
    ("paid the Visa bill 3,000 from ENBD", SARA, ENBD, VISA),
    ("paid the mastercard bill 1,350", SARA, ENBD, MASTERCARD),         # card named, bank not: the current account
    ("paid off my card 900 from cash", OMAR, CASH, VISA),
    ("move 500 from bank to cash", OMAR, ENBD, CASH),                    # how khaled said it
    ("transfer 500 from ENBD to cash", OMAR, ENBD, CASH),
    ("took 500 from the bank", OMAR, ENBD, CASH),
    ("get 500 cash from atm", OMAR, ENBD, CASH),
    ("cash withdrawal 500", OMAR, ENBD, CASH),
    ("move 500 from bank account to cash on hand", OMAR, ENBD, CASH),
    ("put 2,000 in savings", OMAR, ENBD, ADCB),
])
def test_reads_a_move_between_boxes(message, who, came, went):
    assert payments.is_move(message) and not payments.is_payment(message)
    source, target = payments.move_between(message, [Account.model_validate(a) for a in ACCOUNTS], _me(who))
    assert (str(source.id), str(target.id)) == (came, went)


@pytest.mark.parametrize("message", [
    "groceries 400 cash",
    "Paid 230 at Carrefour on Sara's card yesterday",
    "Should we move 2,000 to savings?",
    "I will withdraw 500 tomorrow",
    "move 1,000 a month to savings",
    "took a taxi for 40",
    "got groceries 300 cash",
    "I got a 500 bonus into the bank",
])
def test_payments_questions_and_plans_are_not_moves(message):
    assert not payments.is_move(message)


def test_a_move_is_recorded_as_a_transfer_not_spending(fake_core):
    as_parent(fake_core)
    res = TestClient(app).post("/chat", json={"message": "took 500 cash out of ENBD"}, headers=AUTH).json()

    assert fake_core.payments == [{"amount": "500", "description": "Moved to Cash at home",
                                   "paidFromAccountId": ENBD, "transferToAccountId": CASH}]
    assert res["reply"].startswith("Moved AED 500 from ENBD current ···4821 to Cash at home, today.")
    assert "doesn't count as spending" in res["reply"]
    assert "comes out of" not in res["reply"]                    # no budget line: nothing was spent


def test_a_card_bill_paid_from_the_bank(fake_core):
    as_parent(fake_core, "Sara")
    TestClient(app).post("/chat", json={"message": "paid the Visa bill 3,000 from ENBD 4821"}, headers=AUTH)
    assert fake_core.payments == [{"amount": "3000", "description": "Card payment, Omar's Visa",
                                   "paidFromAccountId": ENBD, "transferToAccountId": VISA}]


def test_a_family_with_no_cash_box_gets_one_when_moving_cash(fake_core):
    as_parent(fake_core)
    fake_core.accounts = [a for a in fake_core.accounts if a["kind"] != "CASH"]
    res = TestClient(app).post("/chat", json={"message": "move 500 from bank to cash"}, headers=AUTH).json()
    new_cash = "00000000-0000-0000-0000-0000000000e9"
    assert fake_core.payments == [{"amount": "500", "description": "Moved to Cash at home",
                                   "paidFromAccountId": ENBD, "transferToAccountId": new_cash}]
    assert res["reply"].startswith("Moved AED 500 from ENBD current ···4821 to Cash at home")


def test_paying_back_a_debt_goes_to_paying_off_a_debt_not_a_budget():
    assert payments.guess_category("paid back my old debt to Ahmed 1200 from ENBD") == "DEBT"
    assert payments.guess_category("dinner at the mall 300") == "EATING_OUT"


def test_a_kind_no_budget_covers_says_so(fake_core):
    as_parent(fake_core)
    res = TestClient(app).post("/chat", json={"message": "hotel in Hatta 900"}, headers=AUTH).json()
    assert fake_core.payments and fake_core.payments[0]["category"] == "HOTEL"
    assert "No monthly budget counts hotel." in res["reply"]


# ---------------------------------------------------------------- pocket money and charity (khaled 2026-12-27)

@pytest.mark.parametrize("message, expected", [
    ("donated 200 to the Red Crescent", "CHARITY"),
    ("zakat 1,000 from ENBD", "CHARITY"),
    ("gave 50 to charity", "CHARITY"),
    ("sadaqah 20 cash", "CHARITY"),
])
def test_charity_is_its_own_kind(message, expected):
    assert payments.is_payment(message)
    assert payments.read_payments(message)[0].category == expected


@pytest.mark.parametrize("message, yes", [
    ("gave Layla 50 pocket money", True),
    ("gave Adam his weekly pocket money 30 cash", True),
    ("paid Layla's allowance 60 from ENBD", True),
    ("Layla's pocket money should be 60 a week", False),
    ("How much pocket money did Layla get?", False),
    ("set Adam's pocket money to 40", False),
    ("give Layla 50 pocket money every week", False),
])
def test_pocket_money_given_is_told_apart_from_a_plan(message, yes):
    assert payments.is_pocket_money(message) is yes


def test_pocket_money_said_in_chat_goes_to_that_childs_wallet(fake_core):
    as_parent(fake_core)
    res = TestClient(app).post("/chat", json={"message": "gave Layla 50 pocket money"}, headers=AUTH).json()

    assert fake_core.payments == [{"amount": "50", "description": "Pocket money for Layla", "category": "POCKET_MONEY",
                                   "paidFromAccountId": CASH, "forMemberId": MEMBERS[2]["id"]}]
    assert res["reply"].startswith("Gave Layla AED 50 pocket money from")
    assert "Layla's wallet" in res["reply"]


def test_pocket_money_from_a_named_account(fake_core):
    as_parent(fake_core)
    TestClient(app).post("/chat", json={"message": "paid Adam's allowance 30 from ENBD"}, headers=AUTH)
    assert fake_core.payments[0]["paidFromAccountId"] == ENBD
    assert fake_core.payments[0]["forMemberId"] == MEMBERS[3]["id"]


def test_pocket_money_with_no_child_named_asks_which(fake_core):
    as_parent(fake_core)
    res = TestClient(app).post("/chat", json={"message": "gave 50 pocket money cash"}, headers=AUTH).json()
    assert fake_core.payments == []
    assert "Layla or Adam" in res["reply"]


def test_charity_said_in_chat_is_recorded_as_charity(fake_core):
    as_parent(fake_core)
    TestClient(app).post("/chat", json={"message": "donated 200 to the Red Crescent"}, headers=AUTH)
    assert fake_core.payments[0]["category"] == "CHARITY"


# ---------------------------------------------------------------- the parents' own pocket money (khaled 2026-12-28)

@pytest.mark.parametrize("message", [
    "haircut 60 from my pocket money",
    "paid 40 for a haircut from my pocket money",
    "coffee 18 for myself",
    "treated myself to a book 75",
])
def test_a_parents_own_spending_counts_in_their_pocket_money(message):
    assert payments.is_payment(message)
    assert not payments.is_pocket_money(message)
    assert payments.read_payments(message)[0].category == "PARENTS_POCKET"


def test_pocket_money_for_a_child_is_still_for_the_child():
    assert payments.is_pocket_money("gave Layla 50 pocket money")
    assert payments.guess_category("gave Layla 50 pocket money") != "PARENTS_POCKET"
