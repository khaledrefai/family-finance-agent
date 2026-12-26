"""A family can count in another currency (core: Countries). Amounts typed with its words read the same as dirhams."""
from datetime import date

from app import gatekeeper, payments, spend_parser


def test_kid_spend_in_pounds():
    s = spend_parser.parse_spend("12 gbp lunch", date(2026, 12, 26)).spend
    assert s is not None and s.items[0].amount == "12"
    assert "gbp" not in s.items[0].description.lower()
    signed = spend_parser.parse_spend("£5 comic", date(2026, 12, 26)).spend
    assert signed is not None and signed.items[0].amount == "5" and "£" not in signed.items[0].description


def test_parent_payment_in_dollars():
    paid = payments.read_payments("I bought groceries with 400 usd")
    assert [p.amount for p in paid] == ["400"]
    assert "usd" not in paid[0].description.lower()


def test_question_amount_in_euros_or_rupees():
    assert gatekeeper.amount_in("can we afford a EUR 1,200 weekend away?") == "1,200"
    assert gatekeeper.amount_in("can I buy shoes for 2500 rupees") == "2500"
    assert gatekeeper.amount_in("can I buy headphones for AED 300?") == "300"
