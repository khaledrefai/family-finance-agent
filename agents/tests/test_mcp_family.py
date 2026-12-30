"""Claude/ChatGPT for a signed-in member: roles, money boxes, requests, and the token check."""

import asyncio
import base64
import json

import httpx

from app import mcp_family
from app.core_client import CoreClient

FAMILY = "00000000-0000-0000-0000-00000000f001"
OMAR, LAYLA = "00000000-0000-0000-0000-0000000000a2", "00000000-0000-0000-0000-0000000000c1"
VISA = "00000000-0000-0000-0000-0000000000e3"
REQ = "00000000-0000-0000-0000-0000000000r1".replace("r", "0")


def me(role: str, member: str) -> dict:
    return {"memberId": member, "displayName": "Omar" if role == "PARENT" else "Layla", "role": role,
            "ageBand": "ADULT" if role == "PARENT" else "TEEN_13_17", "familyId": FAMILY, "familyName": "Demo",
            "currency": "AED"}


class Core:
    def __init__(self, role: str = "PARENT"):
        self.who = me(role, OMAR if role == "PARENT" else LAYLA)
        self.sent: list[tuple[str, str, dict | None]] = []

    def __call__(self, req: httpx.Request) -> httpx.Response:
        body = json.loads(req.content) if req.content else None
        self.sent.append((req.method, req.url.path, body))
        p = req.url.path
        if p == "/api/me":
            return httpx.Response(200, json=self.who)
        if p == "/api/accounts":
            return httpx.Response(200, json=[
                {"id": VISA, "kind": "CREDIT_CARD", "label": "Omar's Visa", "last4": "7710", "ownerId": OMAR},
                {"id": "00000000-0000-0000-0000-0000000000e5", "kind": "CASH", "label": "Cash at home"}])
        if p == "/api/family/members":
            return httpx.Response(200, json=[{"id": LAYLA, "displayName": "Layla", "role": "CHILD", "ageBand": "TEEN_13_17"}])
        if p == "/api/payments":
            return httpx.Response(201, json={"id": "p1", "amount": {"minor": 12000, "currency": "AED", "text": "AED 120"},
                                             "paidFrom": "Omar's Visa"})
        if p == "/api/requests/assess":
            return httpx.Response(200, json={"amount": {"minor": 3500, "currency": "AED", "text": "AED 35"},
                                             "blocked": False, "facts": ["It costs AED 35."]})
        if p == "/api/requests" and req.method == "POST":
            return httpx.Response(201, json={"id": REQ, "title": body["title"], "amountMinor": body["amountMinor"],
                                             "currency": "AED", "status": "PENDING"})
        if p.endswith("/approve"):
            return httpx.Response(200, json={"id": REQ, "amountMinor": 6500, "currency": "AED", "status": "APPROVED"})
        if p == "/api/plan/cashflow":
            return httpx.Response(200, json={"upcoming": [{"commitmentId": "00000000-0000-0000-0000-0000000002c4",
                                                           "name": "Streaming bundle", "dueOn": "2027-01-02",
                                                           "amount": {"minor": 5900, "currency": "AED", "text": "AED 59"}}]})
        if p.endswith("/paid"):
            return httpx.Response(200, json={})
        return httpx.Response(404, json={"detail": "not here"})


def use(monkeypatch, core: Core) -> None:
    transport = httpx.MockTransport(core)
    monkeypatch.setattr(mcp_family, "_core", lambda: CoreClient("t", transport=transport))
    monkeypatch.setattr(mcp_family, "_limit", mcp_family.RateLimit(100))


def test_payment_defaults_to_the_parents_own_card(monkeypatch):
    core = Core()
    use(monkeypatch, core)
    out = mcp_family.record_payment("120", "Groceries", "groceries", shop="Carrefour")
    assert out == {"id": "p1", "amount": "AED 120", "paidFrom": "Omar's Visa"}
    _, _, body = next(s for s in core.sent if s[1] == "/api/payments")
    assert body == {"amount": "120", "description": "Groceries", "category": "GROCERIES",
                    "paidFromAccountId": VISA, "merchant": "Carrefour"}


def test_unknown_account_lists_the_familys_boxes(monkeypatch):
    use(monkeypatch, Core())
    assert "Omar's Visa, Cash at home" in mcp_family.record_payment("5", "x", paid_from="gold card")["error"]


def test_a_child_can_never_approve(monkeypatch):
    core = Core("CHILD")
    use(monkeypatch, core)
    assert "Only a parent" in mcp_family.approve_request(REQ)["error"]
    assert "Only a parent" in mcp_family.record_payment("5", "x")["error"]
    assert not any(p.endswith("/approve") for _, p, _ in core.sent)


def test_parent_approves_and_sees_the_amount(monkeypatch):
    use(monkeypatch, Core())
    assert mcp_family.approve_request(REQ, "Enjoy")["amount"] == "AED 65"


def test_child_asks_with_the_cores_own_amount(monkeypatch):
    core = Core("CHILD")
    use(monkeypatch, core)
    out = mcp_family.ask_to_buy("Football socks", "35")
    assert out["sent"] and out["request"]["amount"] == "AED 35"
    _, _, body = next(s for s in core.sent if s[0] == "POST" and s[1] == "/api/requests")
    assert body == {"kind": "SPEND", "title": "Football socks", "amountMinor": 3500}


def test_mark_bill_paid_by_name(monkeypatch):
    core = Core()
    use(monkeypatch, core)
    assert mcp_family.mark_bill_paid("streaming") == {"paid": "Streaming bundle", "dueOn": "2027-01-02", "amount": "AED 59"}
    assert ("POST", "/api/plan/commitments/00000000-0000-0000-0000-0000000002c4/paid", {"dueOn": "2027-01-02"}) in core.sent


def test_pocket_money_goes_to_the_named_child(monkeypatch):
    core = Core()
    use(monkeypatch, core)
    mcp_family.give_pocket_money("layla", "20")
    _, _, body = next(s for s in core.sent if s[1] == "/api/payments")
    assert (body["category"], body["forMemberId"]) == ("POCKET_MONEY", LAYLA)


def test_bad_id(monkeypatch):
    use(monkeypatch, Core())
    assert "id" in mcp_family.undo_payment("not-an-id")["error"]


def token(claims: dict) -> str:
    part = base64.urlsafe_b64encode(json.dumps(claims).encode()).rstrip(b"=").decode()
    return f"h.{part}.s"


def test_verifier_takes_only_connect_page_tokens_the_core_accepts():
    calls = []

    def handle(req: httpx.Request) -> httpx.Response:
        calls.append(req.headers["Authorization"])
        return httpx.Response(200 if "good" in req.headers["Authorization"] else 401, json={})

    v = mcp_family.CoreTokenVerifier(transport=httpx.MockTransport(handle))
    app_login = token({"sub": OMAR})                               # an app login token: no connection id
    good = token({"sub": OMAR, "gid": "g", "cid": "c", "exp": 9}) + "good"
    revoked = token({"sub": OMAR, "gid": "g2", "cid": "c"})
    assert asyncio.run(v.verify_token(app_login)) is None
    assert asyncio.run(v.verify_token(good)).client_id == "c"
    assert asyncio.run(v.verify_token(revoked)) is None
    assert len(calls) == 2                                         # the app login token never reached the core
