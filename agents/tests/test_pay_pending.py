from app.core_client import UntilNextIncome, pay_pending_text


def money(minor: int, text: str) -> dict:
    return {"minor": minor, "currency": "AED", "text": text}


def test_salary_not_in_yet_says_only_what_is_there_can_be_spent():
    u = UntilNextIncome.model_validate({
        "nextIncomeOn": "2027-01-26", "nextIncomeLabel": "Salary", "free": money(10_000, "AED 100"), "why": [],
        "payPending": [{"name": "Salary", "on": "2026-12-26", "amount": money(2_500_000, "AED 25,000")}],
        "freeAfterPay": money(340_300, "AED 3,403"),
    })
    text = pay_pending_text(u)
    assert "only AED 100 can be spent now" in text
    assert "AED 3,403 is free until Salary on 26 Jan" in text


def test_nothing_pending_says_nothing():
    u = UntilNextIncome.model_validate({"free": money(10_000, "AED 100"), "why": []})
    assert pay_pending_text(u) is None


def test_short_cycle_lists_the_bills_and_a_stale_balance():
    from app.core_client import dues_text
    u = UntilNextIncome.model_validate({
        "free": money(-619_700, "-AED 6,197"), "why": [], "typedBeforePay": "Salary",
        "dues": [{"name": "Rent", "on": "2027-01-01", "amount": money(900_000, "AED 9,000"), "commitmentId": "x"}],
    })
    text = dues_text(u)
    assert "typed before it came in" in text
    assert "Rent 01 Jan AED 9,000" in text
