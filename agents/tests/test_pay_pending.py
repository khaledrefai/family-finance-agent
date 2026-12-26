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
