"""Home needs and this week's groceries in Chat: words in, the core's facts out, never an order."""

import json

import httpx

from app.graph import Agent, orchestrator
from app.home_needs import HOW_TO_BUY, is_groceries_buy, is_home_needs_question, read_new_need
from app.llm import numbers_ok
from tests.conftest import FakeCore
from tests.test_planner import me

M = lambda minor: {"minor": minor, "currency": "AED", "text": f"AED {minor // 100}"}  # noqa: E731

BOARD = {
    "free": M(25800), "nextPayOn": "2027-01-17", "fitCount": 1, "fitTotal": M(18000), "freeLeft": M(7800), "bought": [],
    "facts": ["AED 258 is free until pay day on 17 January, after the bills and budgets.",
              "1 of 2 fit now: Bed sheets for the kids' rooms, AED 180 together, leaving AED 78 free."],
    "waiting": [
        {"id": "n1", "name": "Vacuum cleaner", "price": M(45000), "best": None, "bestStore": None,
         "fit": "WAIT", "waitingSince": "November 2026"},
        {"id": "n2", "name": "Bed sheets for the kids' rooms", "price": M(18000), "best": None, "bestStore": None,
         "fit": "FITS", "waitingSince": "November 2026"},
    ],
}


class NeedsCore(FakeCore):
    def __init__(self, who="Sara"):
        super().__init__(who)
        self.added: list[dict] = []
        self.priced: list[str] = []
        self.orders: list[str] = []

    def handler(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/api/home-needs" and request.method == "GET":
            return httpx.Response(200, json=BOARD)
        if path == "/api/home-needs" and request.method == "POST":
            body = json.loads(request.content)
            self.added.append(body)
            new = {"id": "n3", "name": body["name"], "price": M(90000) if body.get("estimate") else None, "best": None,
                   "bestStore": None, "fit": "WAIT", "waitingSince": None}
            return httpx.Response(200, json={**BOARD, "waiting": BOARD["waiting"] + [new]})
        if path.startswith("/api/home-needs/") and path.endswith("/prices"):
            self.priced.append(path.split("/")[3])
            n2 = {**BOARD["waiting"][1], "best": M(15900), "bestStore": "IKEA", "price": M(15900)}
            return httpx.Response(200, json={
                "comparison": {"facts": ["I compared 4 offers from 3 shops for \"Bed sheets\" (live prices).",
                                         "Best re-checked total: AED 159 at IKEA (AED 159 + free delivery)."]},
                "board": {**BOARD, "waiting": [BOARD["waiting"][0], n2]}})
        if path.startswith("/api/orders"):
            self.orders.append(path)
            return httpx.Response(403, json={"detail": "Only a parent can place or cancel an order, in the app"})
        if path == "/api/meals/shop":
            return httpx.Response(200, json={"facts": [
                "I found 20 of 23 items in the shops (live prices, checked at 10:00 on 28 Dec).",
                "At the cheapest shop for each item the list comes to AED 251; our saved prices say AED 264.50.",
                "All in one place: Lulu Hypermarket has 18 of 23 for AED 230, without the other 5.",
                "Groceries budget left this month: AED 2,387.50, about AED 690 a week.",
                "Delivery isn't included: each shop charges it once per order."]})
        return super().handler(request)


def test_words_are_recognised():
    assert is_home_needs_question("what home needs can we buy now?")
    assert is_home_needs_question("put off a new mattress for 900")
    assert is_groceries_buy("order this week's groceries")
    assert is_groceries_buy("buy the groceries for me")
    assert not is_home_needs_question("where did Layla's money go?")
    assert not is_groceries_buy("I bought groceries with 400 aed".replace("groceries", "milk"))


def test_a_new_need_is_read_with_its_estimate_as_typed():
    assert read_new_need("put off a new mattress for 900") == ("New mattress", "900")
    assert read_new_need("add curtains to home needs") == ("Curtains", None)
    assert read_new_need("add a rice cooker for AED 120 to the list") == ("Rice cooker", "120")


def test_the_list_says_what_fits_in_the_cores_words():
    core = NeedsCore()
    out = orchestrator.invoke({"message": "which home needs fit now?", "role": "PARENT"},
                              config={"configurable": {"core": core.client(), "me": me(core)}})
    assert out["agent"] is Agent.SHOPPER
    reply = out["reply"]
    assert "AED 258 is free until pay day" in reply
    assert "Vacuum cleaner: AED 450, waits, waiting since November 2026." in reply
    assert "fits now" in reply and HOW_TO_BUY in reply
    assert numbers_ok(reply, BOARD["facts"] + ["AED 450", "AED 180", "November 2026"])


def test_buy_finds_the_price_and_never_orders():
    core = NeedsCore()
    out = orchestrator.invoke({"message": "buy the bed sheets from our home needs", "role": "PARENT"},
                              config={"configurable": {"core": core.client(), "me": me(core)}})
    assert core.priced == ["n2"]
    assert core.orders == []
    assert "Best re-checked total: AED 159 at IKEA" in out["reply"]
    assert "Buy it for me" in out["reply"] and "demo order" in out["reply"]


def test_put_off_adds_to_the_list():
    core = NeedsCore()
    out = orchestrator.invoke({"message": "put off a new mattress for 900", "role": "PARENT"},
                              config={"configurable": {"core": core.client(), "me": me(core)}})
    assert core.added == [{"name": "New mattress", "estimate": "900"}]
    assert out["reply"].startswith("Added New mattress to home needs.")


def test_groceries_are_priced_and_the_parent_taps_to_buy():
    core = NeedsCore()
    out = orchestrator.invoke({"message": "order this week's groceries", "role": "PARENT"},
                              config={"configurable": {"core": core.client(), "me": me(core)}})
    assert "comes to AED 251" in out["reply"] and "This week's groceries" in out["reply"]
    assert core.orders == []


def test_kids_dont_get_the_list():
    core = NeedsCore("Layla")
    out = orchestrator.invoke({"message": "what home needs are there?", "role": "CHILD"},
                              config={"configurable": {"core": core.client(), "me": me(core)}})
    assert "AED 258" not in out["reply"]
