import httpx
from fastapi.testclient import TestClient

from app.core_client import CoreClient, RequestStatus
from app.graph import Agent, orchestrator
from app.main import app


def route(text: str) -> Agent:
    return orchestrator.invoke({"message": text})["agent"]


def test_routes_to_the_right_agent():
    assert route("Can I buy these headphones from noon?") == Agent.GATEKEEPER
    assert route("I uploaded the bank statement") == Agent.BOOKKEEPER
    assert route("Gold or an apartment over 10 years?") == Agent.PLANNER
    assert route("Make a meal plan for this week") == Agent.PLANNER
    assert route("I want to start a saving challenge") == Agent.COACH


def test_unknown_message_goes_to_gatekeeper():
    assert route("hello") == Agent.GATEKEEPER


def test_chat_requires_a_token():
    client = TestClient(app)
    assert client.post("/chat", json={"message": "hi"}).status_code == 401


def test_chat_routes_with_a_token(fake_core):
    client = TestClient(app)
    ok = client.post("/chat", json={"message": "can I buy a toy?"}, headers={"Authorization": "Bearer x"})
    assert ok.status_code == 200
    assert ok.json()["agent"] == "gatekeeper"


def test_core_client_parses_typed_responses_and_sends_token():
    def handler(request: httpx.Request) -> httpx.Response:
        assert request.headers["Authorization"] == "Bearer t0ken"
        return httpx.Response(200, json=[{
            "id": "11111111-1111-1111-1111-111111111111",
            "requesterId": "00000000-0000-0000-0000-0000000000c1",
            "kind": "ASK_TO_BUY", "title": "Headphones", "amountMinor": 30000, "currency": "AED",
            "status": "PENDING", "createdAt": "2026-10-22T10:00:00Z",
        }])

    client = CoreClient("t0ken", base_url="http://core", transport=httpx.MockTransport(handler))
    [req] = client.list_requests()
    assert req.amountMinor == 30000
    assert req.status is RequestStatus.PENDING


def test_a_parent_asking_how_the_month_is_going_gets_the_budget_figures():
    from types import SimpleNamespace as NS
    from app.graph import month_answer

    assert orchestrator.invoke({"message": "How are we doing this month?", "role": "PARENT"})["agent"] == Agent.PLANNER
    assert orchestrator.invoke({"message": "How are we doing this month?", "role": "CHILD"})["agent"] != Agent.PLANNER
    m = lambda t: NS(text=t)
    core = NS(budgets=lambda: NS(monthLabel="December", daysLeft=3, spent=m("AED 2,552.50"), limit=m("AED 6,700"), lines=[
        NS(label="Eating out", state="OVER", spent=m("AED 880"), limit=m("AED 700")),
        NS(label="Groceries", state="OK", spent=m("AED 1,200"), limit=m("AED 3,000")),
    ]))
    words = month_answer(core)
    assert "AED 2,552.50 spent of AED 6,700" in words
    assert "Eating out is over: AED 880 of AED 700." in words
    assert "Groceries" not in words
