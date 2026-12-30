"""Claude and ChatGPT for a signed-in family member (MCP with OAuth), at https://<domain>/family/mcp.

Each person connects with their own app login on the app's /connect page (the core is the OAuth server:
core/.../oauth). The assistant then calls these tools with that member's short-lived token, so the core applies the
same roles and checks as the app: a parent records payments and approves requests, a child asks to buy and logs
spending, and a child can never approve anything. The core also lets these tokens reach only the endpoints used here
(ConnectedAppFilter), and a parent can disconnect any of the family's connections in Family > Settings.
The core does every sum; the assistant only puts the answers into words. No real money moves.

The no-sign-in demo connector (app/mcp_demo.py, /mcp) is separate and unchanged.
"""

from __future__ import annotations

import base64
import hashlib
import json
import time
from datetime import date
from typing import Any
from uuid import UUID

import httpx

from mcp.server.auth.middleware.auth_context import get_access_token
from mcp.server.auth.provider import AccessToken
from mcp.server.auth.settings import AuthSettings
from mcp.server.mcpserver import MCPServer
from mcp.server.transport_security import TransportSecuritySettings
from mcp.types import ToolAnnotations

from .core_client import CoreClient, CoreError, _raise_for_core
from .mcp_demo import _DROP, RateLimit, tidy
from .settings import settings

PATH = "/family/mcp"
# Keep ids here: the assistant needs them to approve a request or undo a payment
_KEEP_IDS = frozenset(_DROP - {"id", "commitmentId", "requesterId"})

READ = ToolAnnotations(readOnlyHint=True, destructiveHint=False, idempotentHint=True, openWorldHint=False)
WRITE = ToolAnnotations(readOnlyHint=False, destructiveHint=False, idempotentHint=False, openWorldHint=False)
UNDO = ToolAnnotations(readOnlyHint=False, destructiveHint=True, idempotentHint=True, openWorldHint=False)


class CoreTokenVerifier:
    """A token is good when the core accepts it (signature, expiry, connection still on). Cached briefly."""

    def __init__(self, transport: httpx.AsyncBaseTransport | None = None, ttl_s: float = 30.0):
        self._transport = transport
        self._ttl = ttl_s
        self._seen: dict[str, tuple[float, AccessToken]] = {}

    async def verify_token(self, token: str) -> AccessToken | None:
        key = hashlib.sha256(token.encode()).hexdigest()
        hit = self._seen.get(key)
        if hit and time.monotonic() - hit[0] < self._ttl:
            return hit[1]
        claims = _claims(token)
        if not claims.get("gid"):
            return None   # only tokens from the connect page, never an app login token
        async with httpx.AsyncClient(base_url=settings.core_url, timeout=10.0, transport=self._transport) as http:
            resp = await http.get("/api/me", headers={"Authorization": f"Bearer {token}"})
        if not resp.is_success:
            self._seen.pop(key, None)
            return None
        access = AccessToken(token=token, client_id=str(claims.get("cid", "")), scopes=["family"],
                             expires_at=claims.get("exp"), subject=claims.get("sub"))
        if len(self._seen) > 2000:
            self._seen.clear()
        self._seen[key] = (time.monotonic(), access)
        return access


def _claims(token: str) -> dict:
    """The token's payload, unverified: only to read cid/exp/gid. The core verifies the token on every call."""
    try:
        payload = token.split(".")[1]
        return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
    except (IndexError, ValueError):
        return {}


_limit = RateLimit(settings.mcp_family_per_minute)
_public = settings.public_url.rstrip("/")

server = MCPServer(
    name="Family Finance Coach",
    title="Family Finance Coach",
    website_url=_public,
    token_verifier=CoreTokenVerifier(),
    auth=AuthSettings(issuer_url=_public, resource_server_url=_public + PATH, required_scopes=None,
                      scopes_supported=["family"], validate_token_resource=False),
    instructions=(
        "Family Finance Coach, signed in as one family member (call who_am_i first). Money is the family's own "
        "plan in the app; no real money moves. Every amount comes from the app's money engine: quote amounts exactly "
        "as given and never add up or change numbers yourself. Parents can read the family's money, record "
        "payments, undo them, mark bills paid, give pocket money, and approve or decline the children's requests. "
        "Children can see their own money, ask a parent to buy something and log what they spent; they can never "
        "approve anything. Before any tool that records or approves something, say what you will do and check "
        "with the person. For anything else, point them to the app at " + _public + "."),
)


# ------------------------------------------------------------------ plumbing

def _core() -> CoreClient:
    token = get_access_token()
    if token is None:
        raise PermissionError("Not signed in. Connect again from Claude or ChatGPT")
    return CoreClient(token.token)


def _run(fetch, keep_ids: bool = True) -> Any:
    if not settings.mcp_family_on:
        return {"error": "This connection is switched off for now. Please use the app."}
    if not _limit.allow():
        return {"error": "Too many requests right now. Please try again in a minute."}
    try:
        return tidy(fetch(_core()), _KEEP_IDS if keep_ids else _DROP)
    except PermissionError as e:
        return {"error": str(e)}
    except ValueError:
        return {"error": "That id doesn't look right. List the requests or payments again to get it"}
    except CoreError as e:
        return {"error": e.detail, "status": e.status}
    except httpx.HTTPError:
        return {"error": "The app is not reachable right now. Please try again shortly."}


def _post(core: CoreClient, path: str, body: dict | None = None) -> Any:
    resp = core._http.post(path, json=body)
    _raise_for_core(resp)
    return resp.json() if resp.content else {}


def _parent(core: CoreClient):
    me = core.me()
    if me.role.value != "PARENT":
        raise PermissionError("Only a parent can do that. Ask your parent, or use the app")
    return me


def _child(core: CoreClient):
    me = core.me()
    if me.role.value != "CHILD":
        raise PermissionError("That is for children's logins. As a parent, use the parent tools")
    return me


def _pick_account(core: CoreClient, me, said: str) -> dict:
    """The money box a payment comes out of: by name or last 4 digits; unsaid, the parent's own credit card."""
    accounts = [a for a in core._get("/api/accounts") if a.get("kind") in ("BANK", "CREDIT_CARD", "CASH")]
    said = (said or "").strip().lower()
    if said:
        hits = [a for a in accounts if said in a["label"].lower() or (a.get("last4") and said.endswith(a["last4"]))
                or (said == "cash" and a["kind"] == "CASH")]
    else:
        hits = [a for a in accounts if a["kind"] == "CREDIT_CARD" and a.get("ownerId") == str(me.memberId)]
    if len(hits) != 1:
        names = ", ".join(a["label"] for a in accounts) or "none yet (add one in the app)"
        raise PermissionError(f"Which account or card paid? The family has: {names}")
    return hits[0]


def _pick_child(core: CoreClient, name: str):
    kids = [m for m in core.members() if m.role.value == "CHILD"]
    hits = [k for k in kids if k.displayName.lower() == (name or "").strip().lower()]
    if len(hits) != 1:
        raise PermissionError("Which child? " + ", ".join(k.displayName for k in kids))
    return hits[0]


def _day(text: str) -> str | None:
    if not text.strip():
        return None
    try:
        return date.fromisoformat(text.strip()[:10]).isoformat()
    except ValueError:
        raise PermissionError("Give the day as YYYY-MM-DD")


# ------------------------------------------------------------------ everyone

@server.tool(title="Who am I", annotations=READ)
def who_am_i() -> dict:
    """Who is signed in (name, parent or child, family, currency). Call this first."""
    return _run(lambda core: core._get("/api/me"))


# ------------------------------------------------------------------ parents: read

@server.tool(title="Family money at a glance", annotations=READ)
def family_overview() -> dict:
    """Parents: this month's big picture: money the family has, owed on cards, spent against budgets, saved
    towards goals, and the one thing to do next."""
    return _run(lambda core: (_parent(core), core._get("/api/overview"))[1])


@server.tool(title="Budgets this month", annotations=READ)
def budgets_this_month() -> dict:
    """Parents: each monthly budget: limit, spent, left, over, and where it ends at this pace."""
    return _run(lambda core: (_parent(core), core._get("/api/budgets"))[1])


@server.tool(title="Bills and pay day", annotations=READ)
def bills_and_pay_day() -> dict:
    """Parents: bills coming up (with their ids and due days, for mark_bill_paid), the next pay day and the
    money free until then."""
    def fetch(core: CoreClient) -> dict:
        _parent(core)
        c = core._get("/api/plan/cashflow")
        return {"today": c.get("today"), "untilNextPay": c.get("untilNextIncome"), "nextBill": c.get("nextCommitment"),
                "upcomingBills": (c.get("upcoming") or [])[:10], "health": c.get("health"), "notes": c.get("notes")}
    return _run(fetch)


@server.tool(title="Can we afford it?", annotations=READ)
def can_we_afford(amount: str, item: str = "") -> dict:
    """Checks a purchase before buying: money free until pay day, the next bill and the family rules.
    Works for parents and children (a child sees their own wallet). `amount` as typed, e.g. "400". Saves nothing."""
    body = {"amount": amount[:20], **({"title": item[:200]} if item.strip() else {})}
    return _run(lambda core: _post(core, "/api/requests/assess", body))


@server.tool(title="Savings goals", annotations=READ)
def savings_goals() -> dict:
    """Parents: the family's savings goals: target, saved so far, monthly amount and when each is full."""
    return _run(lambda core: (_parent(core), {"goals": core._get("/api/plan/goals")})[1])


@server.tool(title="Money accounts and cards", annotations=READ)
def money_accounts() -> dict:
    """Parents: the family's bank accounts, cards and cash (names to say which one paid)."""
    def fetch(core: CoreClient) -> dict:
        _parent(core)
        keep = ("label", "kind", "last4", "ownerName")
        return {"accounts": [{k: a.get(k) for k in keep} for a in core._get("/api/accounts")]}
    return _run(fetch)


@server.tool(title="Requests", annotations=READ)
def requests_list() -> dict:
    """The children's requests to buy something, newest first, with status and the app's note. A parent sees all
    of them (use the id to approve or decline); a child sees their own."""
    def fetch(core: CoreClient) -> dict:
        names = {str(m.id): m.displayName for m in core.members()}
        out = []
        for r in core._get("/api/requests"):
            r["child"] = names.get(str(r.get("requesterId")), None)
            r["amount"] = _money_text(r.pop("amountMinor", 0), r.get("currency", ""))
            out.append(r)
        return {"requests": out}
    return _run(fetch)


def _money_text(minor: int, currency: str) -> str:
    """Display only: the core sends a request's amount in fils/cents. Shown like the core's other amounts."""
    from decimal import Decimal
    value = Decimal(minor).scaleb(-2)
    text = f"{value:,.2f}".removesuffix(".00")
    return f"{currency} {text}".strip()


@server.tool(title="Month summary", annotations=READ)
def month_summary(month: str = "") -> dict:
    """Parents: the month summary: headline, what went well, what to watch, budgets, goals and the kids.
    `month` as YYYY-MM; empty means this month."""
    def fetch(core: CoreClient) -> dict:
        _parent(core)
        s = core.month_summary(month[:7] or None)
        out = {k: s.get(k) for k in ("monthLabel", "periodLabel", "running", "headline", "story", "wentWell",
                                    "toWatch", "budgetSpent", "budgetLimit", "budgets", "goals", "kids", "saver")}
        for k in ("headline", "story"):
            if isinstance(out.get(k), dict):
                out[k] = out[k].get("text")
        for k in ("wentWell", "toWatch"):
            if isinstance(out.get(k), list):
                out[k] = [w.get("text") if isinstance(w, dict) else w for w in out[k]]
        return out
    return _run(fetch)


# ------------------------------------------------------------------ parents: write

@server.tool(title="Record a payment", annotations=WRITE)
def record_payment(amount: str, description: str, category: str = "OTHER", paid_from: str = "", shop: str = "",
                   day: str = "") -> dict:
    """Parents: record something the family paid for, like the app's Add spending. `amount` as said ("120" or
    "45.50"); `category` is one of GROCERIES, EATING_OUT, ENTERTAINMENT, TRANSPORT, SHOPPING, HOTEL, HEALTH, HOME,
    PARENTS_POCKET, CHARITY, DEBT, OTHER; `paid_from` names the account or card (empty = your own credit card);
    `day` as YYYY-MM-DD (empty = today). Returns the payment with its id (for undo_payment), the budget left and
    any warning. Confirm with the person first."""
    def fetch(core: CoreClient) -> dict:
        me = _parent(core)
        account = _pick_account(core, me, paid_from)
        body = {"amount": amount[:20], "description": description[:255], "category": category.upper()[:40],
                "paidFromAccountId": account["id"], "merchant": shop[:160] or None, "occurredOn": _day(day)}
        return _post(core, "/api/payments", {k: v for k, v in body.items() if v is not None})
    return _run(fetch)


@server.tool(title="Undo a payment", annotations=UNDO)
def undo_payment(payment_id: str) -> dict:
    """Parents: take back a payment recorded by mistake (its id from record_payment). Confirm first."""
    def fetch(core: CoreClient) -> dict:
        _parent(core)
        resp = core._http.delete(f"/api/payments/{UUID(payment_id)}")
        _raise_for_core(resp)
        return {"undone": True}
    return _run(fetch)


@server.tool(title="Mark a bill paid", annotations=WRITE)
def mark_bill_paid(bill: str, due_on: str = "", paid_from: str = "") -> dict:
    """Parents: a bill is paid, so the plan stops setting money aside for it. `bill` is its name or id from
    bills_and_pay_day; `due_on` which payment (YYYY-MM-DD, empty = the next one); `paid_from` the account it came
    out of (empty = it is already out of the balance you typed). Confirm first."""
    def fetch(core: CoreClient) -> dict:
        me = _parent(core)
        upcoming = core._get("/api/plan/cashflow").get("upcoming") or []
        b = bill.strip().lower()
        hits = [u for u in upcoming if b in (u.get("name") or "").lower() or b == str(u.get("commitmentId"))]
        if due_on.strip():
            hits = [u for u in hits if u.get("dueOn") == _day(due_on)]
        if not hits:
            raise PermissionError("No coming bill by that name. Bills: "
                                  + ", ".join(sorted({u.get("name", "") for u in upcoming})))
        u = sorted(hits, key=lambda x: x.get("dueOn", ""))[0]
        body = {"dueOn": u["dueOn"]}
        if paid_from.strip():
            body["accountId"] = _pick_account(core, me, paid_from)["id"]
        _post(core, f"/api/plan/commitments/{u['commitmentId']}/paid", body)
        return {"paid": u.get("name"), "dueOn": u["dueOn"], "amount": u.get("amount")}
    return _run(fetch)


def _decide(core: CoreClient, request_id: str, verb: str, note: str) -> dict:
    _parent(core)
    r = _post(core, f"/api/requests/{UUID(request_id)}/{verb}", {"note": note[:500]} if note else None)
    r["amount"] = _money_text(r.pop("amountMinor", 0), r.get("currency", ""))
    return r


@server.tool(title="Approve a request", annotations=WRITE)
def approve_request(request_id: str, note: str = "") -> dict:
    """Parents: say yes to a child's request (id from requests_list). The app's rules still apply: a child can
    never approve their own. Confirm with the parent first."""
    return _run(lambda core: _decide(core, request_id, "approve", note))


@server.tool(title="Decline a request", annotations=WRITE)
def decline_request(request_id: str, note: str = "") -> dict:
    """Parents: say no to a child's request (id from requests_list), with an optional kind note for the child."""
    return _run(lambda core: _decide(core, request_id, "reject", note))


@server.tool(title="Give pocket money", annotations=WRITE)
def give_pocket_money(child: str, amount: str, paid_from: str = "") -> dict:
    """Parents: give a child pocket money: it leaves your account (or `paid_from`) and lands in the child's wallet
    in the app (demo money). `child` by first name. Confirm first."""
    def fetch(core: CoreClient) -> dict:
        me = _parent(core)
        kid = _pick_child(core, child)
        account = _pick_account(core, me, paid_from or "")
        return _post(core, "/api/payments", {"amount": amount[:20], "description": f"Pocket money for {kid.displayName}",
                                             "category": "POCKET_MONEY", "paidFromAccountId": account["id"],
                                             "forMemberId": str(kid.id)})
    return _run(fetch)


# ------------------------------------------------------------------ children (13 and over, with a parent's permission)

@server.tool(title="My money", annotations=READ)
def my_money() -> dict:
    """Children: my wallet (demo money), what came in and went out lately, and my savings jar."""
    return _run(lambda core: (_child(core), core._get("/api/wallet"))[1], keep_ids=False)


@server.tool(title="Ask a parent to buy something", annotations=WRITE)
def ask_to_buy(item: str, amount: str) -> dict:
    """Children: send a parent a request to buy something (`amount` as typed, e.g. "45"). The app checks it first
    (wallet, savings jar, family rules) and a parent decides in the app or here. Check with the child first."""
    def fetch(core: CoreClient) -> dict:
        _child(core)
        check = _post(core, "/api/requests/assess", {"amount": amount[:20], "title": item[:200]})
        if check.get("blocked"):
            return {"sent": False, "why": check.get("facts")}
        # The core read the amount; its own figure in fils goes back to it unchanged
        made = _post(core, "/api/requests", {"kind": "SPEND", "title": item[:200],
                                             "amountMinor": check["amount"]["minor"]})
        made["amount"] = _money_text(made.pop("amountMinor", 0), made.get("currency", ""))
        return {"sent": True, "request": made, "check": check.get("facts")}
    return _run(fetch)


@server.tool(title="Log what I spent", annotations=WRITE)
def log_my_spending(item: str, amount: str, category: str = "OTHER", shop: str = "") -> dict:
    """Children: write down something I bought with my own money. `category` is one of SCHOOL_CANTEEN, SNACKS,
    SUGARY_DRINKS, EATING_OUT, IN_GAME_PURCHASES, TOYS_AND_HOBBIES, BOOKS_AND_STATIONERY, CLOTHES_AND_ACCESSORIES,
    TRANSPORT, GIFTS_AND_CHARITY, OTHER."""
    def fetch(core: CoreClient) -> dict:
        _child(core)
        entry = {"amount": amount[:20], "description": item[:200], "category": category.upper()[:40],
                 **({"merchant": shop[:160]} if shop.strip() else {})}
        return _post(core, "/api/spend", {"items": [entry], "loggedText": f"{item} {amount}"[:300]})
    return _run(fetch, keep_ids=False)


def asgi_app():
    return server.streamable_http_app(
        streamable_http_path=PATH,
        json_response=True,
        stateless_http=True,
        transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=False),
    )
