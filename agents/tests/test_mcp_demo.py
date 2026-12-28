"""The demo family's MCP server: read-only, demo family only, tidy answers."""

import json

import httpx
from fastapi.testclient import TestClient

from app import mcp_demo
from app.main import app

DEMO = "00000000-0000-0000-0000-00000000f001"
OMAR = "00000000-0000-0000-0000-0000000000a2"


def fake_core(family_id: str = DEMO, role: str = "PARENT", seen: list | None = None) -> httpx.MockTransport:
    def handle(req: httpx.Request) -> httpx.Response:
        if seen is not None:
            seen.append((req.method, req.url.path))
        path = req.url.path
        if path == "/api/auth/login":
            return httpx.Response(200, json={"accessToken": "t", "tokenType": "Bearer", "expiresIn": 28800})
        if path == "/api/me":
            return httpx.Response(200, json={"memberId": OMAR, "displayName": "Omar", "role": role,
                                             "ageBand": "ADULT", "familyId": family_id, "familyName": "Demo",
                                             "currency": "AED"})
        if path == "/api/overview":
            return httpx.Response(200, json={"have": {"minor": 4490000, "currency": "AED", "text": "AED 44,900"},
                                             "next": {"title": "Adam asks", "href": "#needs-you", "id": "x"}})
        if path == "/api/requests/assess":
            return httpx.Response(200, json={"verdict": "DOES_NOT_FIT",
                                             "amount": {"minor": 40000, "currency": "AED", "text": "AED 400"}})
        if path == "/api/family/members":
            return httpx.Response(200, json=[{"id": "00000000-0000-0000-0000-0000000000c2", "displayName": "Adam",
                                              "role": "CHILD", "ageBand": "CHILD_6_9"}])
        if path == "/api/requests":
            return httpx.Response(200, json=[{"id": "r1", "requesterId": "00000000-0000-0000-0000-0000000000c2",
                                              "title": "Football", "amountMinor": 6500, "currency": "AED",
                                              "status": "PENDING"}])
        return httpx.Response(404, json={"detail": "not here"})
    return httpx.MockTransport(handle)


def use(monkeypatch, transport: httpx.MockTransport) -> None:
    monkeypatch.setattr(mcp_demo, "_session", mcp_demo.DemoSession(transport))
    monkeypatch.setattr(mcp_demo, "_limit", mcp_demo.RateLimit(100))


def test_tidy_turns_money_into_text_and_drops_drawing_fields():
    assert mcp_demo.tidy({"left": {"minor": 1, "currency": "AED", "text": "AED 0.01"}, "fillBp": 3, "x": None,
                          "lines": [{"id": "a", "label": "Groceries"}]}) == {"left": "AED 0.01",
                                                                           "lines": [{"label": "Groceries"}]}


def test_overview_reads_the_demo_family(monkeypatch):
    use(monkeypatch, fake_core())
    assert mcp_demo.family_overview() == {"have": "AED 44,900", "next": {"title": "Adam asks"}}


def test_refuses_any_family_but_the_demo_one(monkeypatch):
    use(monkeypatch, fake_core(family_id="00000000-0000-0000-0000-00000000beef"))
    assert "not a parent of the demo family" in mcp_demo.family_overview()["error"]


def test_refuses_a_child_login(monkeypatch):
    use(monkeypatch, fake_core(role="CHILD"))
    assert "error" in mcp_demo.family_overview()


def test_can_we_afford_only_asks_the_check(monkeypatch):
    seen: list = []
    use(monkeypatch, fake_core(seen=seen))
    assert mcp_demo.can_we_afford("400", "bike") == {"verdict": "DOES_NOT_FIT", "amount": "AED 400"}
    posts = [p for m, p in seen if m == "POST"]
    assert posts == ["/api/auth/login", "/api/requests/assess"]   # the login and the check: nothing is saved


def test_kids_requests_name_the_child(monkeypatch):
    use(monkeypatch, fake_core())
    r = mcp_demo.kids_requests()["requests"][0]
    assert (r["child"], r["amount"], r["title"]) == ("Adam", "AED 65.00", "Football")


def test_switched_off(monkeypatch):
    use(monkeypatch, fake_core())
    monkeypatch.setattr(mcp_demo.settings, "mcp_demo", "off")
    assert mcp_demo.family_overview() == {"error": "The demo connection is switched off."}


def test_rate_limit(monkeypatch):
    use(monkeypatch, fake_core())
    monkeypatch.setattr(mcp_demo, "_limit", mcp_demo.RateLimit(1))
    mcp_demo.family_overview()
    assert "Too many" in mcp_demo.family_overview()["error"]


def test_every_tool_is_read_only_over_http(monkeypatch):
    use(monkeypatch, fake_core())
    headers = {"accept": "application/json, text/event-stream", "content-type": "application/json"}
    with TestClient(app) as client:
        init = client.post("/mcp", headers=headers, json={
            "jsonrpc": "2.0", "id": 1, "method": "initialize",
            "params": {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "t", "version": "1"}}})
        assert init.status_code == 200
        tools = client.post("/mcp", headers=headers, json={"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
        listed = tools.json()["result"]["tools"]
        assert {t["name"] for t in listed} == {"family_overview", "budgets_this_month", "bills_and_pay_day",
                                               "can_we_afford", "savings_goals", "kids_requests", "month_summary"}
        assert all(t["annotations"]["readOnlyHint"] for t in listed)
        call = client.post("/mcp", headers=headers, json={"jsonrpc": "2.0", "id": 3, "method": "tools/call",
                                                          "params": {"name": "family_overview", "arguments": {}}})
        text = call.json()["result"]["content"][0]["text"]
        assert json.loads(text)["have"] == "AED 44,900"
        assert client.get("/health").json() == {"status": "UP"}   # the app's own routes still win
