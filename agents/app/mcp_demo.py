"""The demo family as an MCP server, so a judge can ask about it from Claude or ChatGPT.

Read-only and for the demo family ONLY. There is no sign-in: anyone with the address can read the sample data
(the same data the demo logins on the website show). It logs in to the core as one demo parent, refuses to run
for any other family, and only reads: it has no tool that records, approves or changes anything.
The core still does every sum; Claude or ChatGPT only puts the answer into words.

Address: https://<domain>/mcp (the web app forwards /mcp here). Turn it off with AGENTS_MCP_DEMO=off.
A version for real families needs OAuth sign-in first (planned after the championship).
"""

from __future__ import annotations

import threading
import time
from collections import deque
from decimal import Decimal
from typing import Any
from uuid import UUID

import httpx

from mcp.server.mcpserver import MCPServer
from mcp.server.transport_security import TransportSecuritySettings
from mcp.types import ToolAnnotations

from .core_client import CoreClient, CoreError
from .settings import settings

# The seeded demo family (core/src/main/resources/db/seed/R__demo_family.sql). Nothing else is ever served.
DEMO_FAMILY_ID = UUID("00000000-0000-0000-0000-00000000f001")

# Fields the app needs for drawing that only add noise for a chat assistant
_DROP = {"fillBp", "pastBp", "fromBp", "toBp", "minor", "id", "commitmentId", "requesterId", "productUrl", "href",
         "button", "kidPages", "needsWords", "steps", "months", "offer"}

READ_ONLY = ToolAnnotations(readOnlyHint=True, destructiveHint=False, idempotentHint=True, openWorldHint=False)


class DemoOff(Exception):
    pass


class DemoSession:
    """Logs in as the demo parent and keeps the token until shortly before it runs out."""

    def __init__(self, transport: httpx.BaseTransport | None = None):
        self._transport = transport
        self._token: str | None = None
        self._until = 0.0
        self._lock = threading.Lock()

    def core(self) -> CoreClient:
        with self._lock:
            if self._token is None or time.monotonic() > self._until:
                self._login()
            return CoreClient(self._token, transport=self._transport)

    def _login(self) -> None:
        with httpx.Client(base_url=settings.core_url, timeout=10.0, transport=self._transport) as http:
            resp = http.post("/api/auth/login", json={"username": settings.mcp_demo_user,
                                                      "password": settings.mcp_demo_password})
        if not resp.is_success:
            raise DemoOff("The demo family login did not work")
        body = resp.json()
        token = body["accessToken"]
        me = CoreClient(token, transport=self._transport).me()
        # The safety line: this server is only ever the demo family, and only as a parent
        if me.familyId != DEMO_FAMILY_ID or me.role.value != "PARENT":
            raise DemoOff("This login is not a parent of the demo family")
        self._token = token
        self._until = time.monotonic() + max(60, int(body.get("expiresIn", 3600)) - 300)


class RateLimit:
    """Calls per minute for everyone together: the server has no sign-in, so this keeps one caller from hogging it."""

    def __init__(self, per_minute: int):
        self.per_minute = per_minute
        self._calls: deque[float] = deque()
        self._lock = threading.Lock()

    def allow(self) -> bool:
        now = time.monotonic()
        with self._lock:
            while self._calls and now - self._calls[0] > 60:
                self._calls.popleft()
            if len(self._calls) >= self.per_minute:
                return False
            self._calls.append(now)
            return True


def tidy(value: Any, drop: frozenset[str] | set[str] = _DROP) -> Any:
    """Money objects become their text ("AED 2,552.50"); drawing-only fields (and here ids) go."""
    if isinstance(value, dict):
        if set(value) >= {"minor", "currency", "text"}:
            return value["text"]
        return {k: tidy(v, drop) for k, v in value.items() if k not in drop and v is not None}
    if isinstance(value, list):
        return [tidy(v, drop) for v in value]
    return value


_session = DemoSession()
_limit = RateLimit(settings.mcp_demo_per_minute)

server = MCPServer(
    name="Family Finance Coach (demo family)",
    title="Family Finance Coach demo",
    website_url="https://family-finance-coach.com",
    instructions=(
        "Read-only access to the Family Finance Coach DEMO family (sample data, not a real family): parents Sara "
        "and Omar, children Layla (13) and Adam (9), money in AED. Every amount comes from the app's money engine; "
        "quote amounts exactly as given and never add up or change numbers yourself. Use can_we_afford for any "
        "'can we afford X' question. Nothing can be recorded, approved or changed through these tools; for that, "
        "point the person to the app at https://family-finance-coach.com. Mention that this is sample data."),
)


def _read(fetch) -> Any:
    if not settings.mcp_demo_on:
        return {"error": "The demo connection is switched off."}
    if not _limit.allow():
        return {"error": "Too many questions right now. Please try again in a minute."}
    try:
        return tidy(fetch(_session.core()))
    except DemoOff as e:
        return {"error": str(e)}
    except CoreError as e:
        return {"error": f"The app could not answer ({e.status}): {e.detail}"}
    except httpx.HTTPError:
        return {"error": "The app is not reachable right now. Please try again shortly."}


@server.tool(title="Family money at a glance", annotations=READ_ONLY)
def family_overview() -> dict:
    """The demo family's big picture this month: money they have, owed on cards, spent against budgets, saved
    towards goals, and the one thing to do next."""
    return _read(lambda core: core._get("/api/overview"))


@server.tool(title="Budgets this month", annotations=READ_ONLY)
def budgets_this_month() -> dict:
    """Each monthly budget (groceries, eating out, ...): limit, spent, left, over, and where it ends at this pace."""
    return _read(lambda core: core._get("/api/budgets"))


@server.tool(title="Bills and pay day", annotations=READ_ONLY)
def bills_and_pay_day() -> dict:
    """Bills coming up, the next pay day, money free until then, and notes on the months ahead."""
    def fetch(core: CoreClient) -> dict:
        c = core._get("/api/plan/cashflow")
        return {"today": c.get("today"), "untilNextPay": c.get("untilNextIncome"),
                "nextBill": c.get("nextCommitment"), "upcomingBills": (c.get("upcoming") or [])[:8],
                "monthlyIncome": c.get("income"), "monthlyCommitments": c.get("commitments"),
                "spareEachMonth": c.get("spare"), "health": c.get("health"), "notes": c.get("notes")}
    return _read(fetch)


@server.tool(title="Can we afford it?", annotations=READ_ONLY)
def can_we_afford(amount: str, item: str = "") -> dict:
    """Checks whether the demo family can afford a purchase now: free money until pay day, the next bill and the
    family rules. `amount` in the family's currency, e.g. "400" or "1,250.50"; `item` is what it is, e.g. "bike".
    Only checks: nothing is bought or asked for."""
    body = {"amount": amount[:20], **({"title": item[:80]} if item.strip() else {})}

    def fetch(core: CoreClient) -> dict:
        resp = core._http.post("/api/requests/assess", json=body)
        if not resp.is_success:
            raise CoreError(resp.status_code, (resp.json() or {}).get("detail", "") if resp.content else "")
        return resp.json()
    return _read(fetch)


@server.tool(title="Savings goals", annotations=READ_ONLY)
def savings_goals() -> dict:
    """The family's savings goals: target, saved so far, monthly amount and when each is full."""
    return _read(lambda core: {"goals": core._get("/api/plan/goals")})


@server.tool(title="Kids' requests", annotations=READ_ONLY)
def kids_requests() -> dict:
    """What the children have asked to buy, with status and the app's note on each (approve or decline in the app)."""
    def fetch(core: CoreClient) -> dict:
        names = {m.id: m.displayName for m in core.members()}
        out = []
        for r in core._get("/api/requests"):
            r["child"] = names.get(UUID(r["requesterId"]), "a child") if r.get("requesterId") else None
            # Only display: the core sends whole fils/cents for requests, shown here like its other amounts
            r["amount"] = f'{r.get("currency", "")} {Decimal(r.pop("amountMinor", 0)).scaleb(-2):,}'.strip()
            out.append(r)
        return {"requests": out}
    return _read(fetch)


@server.tool(title="Month summary", annotations=READ_ONLY)
def month_summary(month: str = "") -> dict:
    """The family's month summary: headline, what went well, what to watch, budgets, goals and the kids.
    `month` as YYYY-MM; empty means this month."""
    def fetch(core: CoreClient) -> dict:
        s = core.month_summary(month[:7] or None)
        keep = ("monthLabel", "periodLabel", "running", "headline", "story", "wentWell", "toWatch",
                "budgetSpent", "budgetLimit", "budgetsWithin", "budgets", "goals", "kids", "saver")
        out = {k: s.get(k) for k in keep}
        for k in ("headline", "story", "wentWell", "toWatch"):   # the words only, not how they were written
            if isinstance(out.get(k), dict):
                out[k] = out[k].get("text")
            elif isinstance(out.get(k), list):
                out[k] = [w.get("text") if isinstance(w, dict) else w for w in out[k]]
        return out
    return _read(fetch)


def asgi_app():
    """The /mcp endpoint (streamable HTTP, one JSON answer per call, no sessions to keep)."""
    return server.streamable_http_app(
        streamable_http_path="/mcp",
        json_response=True,
        stateless_http=True,
        # It is reached through the web app's forwarding under the public domain; there are no cookies or
        # sign-in to protect, so the Host check meant for local servers is off.
        transport_security=TransportSecuritySettings(enable_dns_rebinding_protection=False),
    )
