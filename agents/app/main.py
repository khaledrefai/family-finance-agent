"""Agent service HTTP API (FastAPI). Run locally with:  uvicorn app.main:app --reload --port 8000"""

from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel

from uuid import UUID

from .core_client import CoreClient
from .documents import read_document
from .graph import orchestrator
from .spend_story import nudge
from .core_client import CoreError, WaysToSave
from .ways_to_save import write as write_ways_to_save
from . import agent_loop, guard, interview, meals, money_check, outings, planner, shopper, summary
from . import mcp_demo, mcp_family

# Claude and ChatGPT: the demo family with no sign-in at /mcp (read-only; app/mcp_demo.py), and signed-in members
# at /family/mcp (read and write with the member's own login; app/mcp_family.py)
_mcp_demo_app = mcp_demo.asgi_app()
_mcp_family_app = mcp_family.asgi_app()


async def _mcp_app(scope, receive, send):
    path = scope.get("path", "")
    family = path.startswith(mcp_family.PATH) or path.startswith("/.well-known/oauth-protected-resource")
    await (_mcp_family_app if family else _mcp_demo_app)(scope, receive, send)


@asynccontextmanager
async def _lifespan(_app: FastAPI):
    async with mcp_demo.server.session_manager.run(), mcp_family.server.session_manager.run():
        yield


# No public API pages: the web server forwards /agent/* here, so /docs and /openapi.json would show every endpoint
# to anyone on the internet.
app = FastAPI(title="Family Finance Coach - agent service", version="0.1.0", lifespan=_lifespan,
              docs_url=None, redoc_url=None, openapi_url=None)


class ChatIn(BaseModel):
    message: str


class StepOut(BaseModel):
    agent: str      # Bookkeeper, Gatekeeper, Shopper, Planner, Core, or Router
    tool: str
    said: str
    result: str
    ok: bool = True
    changes: bool = False
    refs: list[str] = []   # payments this step recorded; the app shows Undo for them


class ChatOut(BaseModel):
    agent: str
    reply: str
    # "How I worked this out": every step the agent took, in order. With the AI off, one step: the keyword router.
    steps: list[StepOut] = []
    planned: bool = False   # True when Claude chose the steps; False when the keyword router picked one agent


class PricesIn(BaseModel):
    text: str
    requesterId: UUID | None = None       # a parent checking for a child
    paidFromAccountId: UUID | None = None  # a parent's card, for the card bill check


class PricesOut(BaseModel):
    intent: dict | None
    comparison: dict | None   # the core's comparison as it sent it; the app draws the offers from it
    reply: str


class NudgeOut(BaseModel):
    nudge: str | None


def core_for_caller(authorization: str | None = Header(default=None)) -> CoreClient:
    """A core client that acts as the caller. Tests replace this with a fake core."""
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing bearer token")
    return CoreClient(authorization.removeprefix("Bearer "))


@app.get("/health")
def health() -> dict:
    return {"status": "UP"}


@app.post("/chat", response_model=ChatOut)
def chat(body: ChatIn, core: CoreClient = Depends(core_for_caller)) -> ChatOut:
    # The member's token is passed straight through to the core API, so an agent can never do more
    # than the member themselves is allowed to.
    me = core.me()
    message = body.message[:1000]
    # The front door: prompt injection and clearly off-topic questions get a fixed reply, before any token is spent
    checked = guard.check_message(message, me.role.value)
    if checked.verdict is not guard.Verdict.OK:
        _audit_blocked(core, message, checked)
        return ChatOut(agent="guard", reply=checked.reply, steps=[StepOut(
            agent="Guard", tool="safety check", said=message[:300], ok=False,
            result=_GUARD_STEP[checked.verdict])])
    again = agent_loop.cached_answer(me, message)
    if again is not None:  # the same words a few seconds ago (a double tap): the same answer, no second run
        return ChatOut(agent=again.agent, reply=again.reply, planned=True,
                       steps=[StepOut(**vars(s)) for s in again.steps])
    try:
        looped = agent_loop.run(core, me, message)
    except CoreError:
        looped = None  # the audit trail couldn't open: answer the fixed way
    if looped is not None:
        return ChatOut(agent=looped.agent, reply=looped.reply, planned=True,
                       steps=[StepOut(**vars(s)) for s in looped.steps])
    result = orchestrator.invoke({"message": message, "role": me.role.value},
                                 config={"configurable": {"core": core, "me": me}})
    agent = result["agent"].value
    refs = result.get("refs") or []
    steps = [StepOut(agent="Router", tool="keyword router", said=message[:300],
                     result=f"Sent to the {agent.capitalize()} by keywords (the AI planner is off or unavailable).")]
    if refs:
        steps.append(StepOut(agent="Bookkeeper", tool="record_payment", said=message[:300], result=result["reply"],
                             changes=True, refs=refs))
    return ChatOut(agent=agent, reply=result["reply"], steps=steps)


def _stopped(text: str, role: str) -> str | None:
    """The search boxes (prices, outings, dinners) get the same front door as Chat for tricks and upset messages.
    Off-topic words are left alone there: the box itself says what it is for, and a search finds nothing."""
    checked = guard.check_message(text, role)
    return checked.reply if checked.verdict in (guard.Verdict.INJECTION, guard.Verdict.CARE) else None


_GUARD_STEP = {
    guard.Verdict.INJECTION: "Stopped: the message tried to change the agent's rules.",
    guard.Verdict.OFF_TOPIC: "Not about the family's money or the app, so no agent was called.",
    guard.Verdict.CARE: "The message sounded upset, so a kind fixed reply pointed to a trusted person. No agent was called.",
}


def _audit_blocked(core: CoreClient, message: str, checked: "guard.GuardResult") -> None:
    """Blocked messages are logged like any agent run, so parents can see them in the agent activity screen."""
    try:
        run_id = core.open_run("ORCHESTRATOR", message)
        core.finish_run(run_id, True, f"{checked.reply}\n\nSteps: Guard.safety_check", None, False, checked.reason,
                        0, 0, 0)
    except CoreError:
        pass  # the audit is best effort here; the reply is the same either way


class ReadOut(BaseModel):
    documentId: UUID | None
    status: str | None
    reply: str


@app.post("/documents/{doc_id}/read", response_model=ReadOut)
def read(doc_id: UUID, core: CoreClient = Depends(core_for_caller)) -> ReadOut:
    """The Bookkeeper reads an uploaded receipt or statement into a draft for a parent to confirm."""
    doc, reply = read_document(core, core.me(), doc_id)
    return ReadOut(documentId=doc.id if doc else None, status=doc.status if doc else None, reply=reply)


@app.post("/prices", response_model=PricesOut)
def prices(body: PricesIn, core: CoreClient = Depends(core_for_caller)) -> PricesOut:
    """'Wireless headphones' -> the shops' prices. The Shopper reads the words; the core searches, ranks and checks."""
    me = core.me()
    if (stopped := _stopped(body.text[:300], me.role.value)) is not None:
        return PricesOut(intent=None, comparison=None, reply=stopped)
    intent, comparison, reply = shopper.compare(core, me, body.text[:300], None, body.requesterId,
                                                body.paidFromAccountId)
    return PricesOut(intent=intent.model_dump(exclude_none=True, mode="json") if intent else None,
                     comparison=comparison, reply=reply)


class OutingsIn(BaseModel):
    text: str = ""
    when: str | None = None   # THIS_MONTH or NEXT_MONTH, from the app's month toggle


class OutingsOut(BaseModel):
    plan: dict | None         # the core's plan as it sent it; the app draws the outings from it
    reply: str


@app.post("/outings", response_model=OutingsOut)
def plan_outings(body: OutingsIn, core: CoreClient = Depends(core_for_caller)) -> OutingsOut:
    """'Something free this weekend' -> outings that fit the fun budget. The Planner reads; the core prices and checks."""
    when = body.when if body.when in ("THIS_MONTH", "NEXT_MONTH") else None
    me = core.me()
    if (stopped := _stopped(body.text[:300], me.role.value)) is not None:
        return OutingsOut(plan=None, reply=stopped)
    plan, reply = outings.plan(core, me, body.text[:300] or "cheaper outings", None, when)
    return OutingsOut(plan=plan, reply=reply)


class MealsIn(BaseModel):
    text: str = ""
    deliveryDays: list[str] | None = None   # busy nights picked in the app (ISO dates); None = read them from the words


class MealsOut(BaseModel):
    plan: dict | None         # the core's plan as it sent it; the app draws the nights and the list from it
    reply: str


@app.post("/meals", response_model=MealsOut)
def plan_meals(body: MealsIn, core: CoreClient = Depends(core_for_caller)) -> MealsOut:
    """'Dinners this week, Tuesday is busy' -> the week's dinners and shopping list. The Planner reads; the core plans."""
    me = core.me()
    if (stopped := _stopped(body.text[:300], me.role.value)) is not None:
        return MealsOut(plan=None, reply=stopped)
    plan, reply = meals.plan(core, me, body.text[:300] or "plan this week's dinners", None,
                             body.deliveryDays[:7] if body.deliveryDays is not None else None)
    return MealsOut(plan=plan, reply=reply)


@app.get("/nudge", response_model=NudgeOut)
def get_nudge(core: CoreClient = Depends(core_for_caller)) -> NudgeOut:
    """'Did you buy lunch today?' for a child who hasn't logged anything today. Parents get nothing."""
    if core.me().role.value != "CHILD":
        return NudgeOut(nudge=None)
    return NudgeOut(nudge=nudge(core.spend_status()))


@app.post("/summary")
def month_summary(month: str | None = None, core: CoreClient = Depends(core_for_caller)) -> dict:
    """The monthly family summary for a parent. The Planner writes its words when the month's facts have changed;
    otherwise this just reads the page. Every number on it is the core's."""
    try:
        return summary.write(core, core.me(), month)
    except CoreError as e:
        raise HTTPException(status_code=e.status, detail=e.detail)


@app.post("/ways-to-save", response_model=WaysToSave)
def ways_to_save(core: CoreClient = Depends(core_for_caller)) -> WaysToSave:
    """This month's Ways to save card for a parent. The Planner writes its words once a month; later calls just read it."""
    try:
        return write_ways_to_save(core, core.me())
    except CoreError as e:
        raise HTTPException(status_code=e.status, detail=e.detail)


class SetupPlanOut(BaseModel):
    reply: str


# The words a new family's parent sends, in effect, by pressing "Make our first plan" at the end of the setup
FIRST_PLAN = "Make our first family plan: split this month into money buckets."


@app.post("/setup/plan", response_model=SetupPlanOut)
def setup_plan(core: CoreClient = Depends(core_for_caller)) -> SetupPlanOut:
    """The last setup step for a new family. The Planner saves a draft of the money buckets with one line per bucket
    (the shares are the core engine's) and explains the month. The parent checks it and presses Confirm in the app;
    the agent can never confirm it."""
    me = core.me()
    if me.role.value != "PARENT":
        raise HTTPException(status_code=403, detail="Only a parent can set up the family's plan")
    return SetupPlanOut(reply=planner.handle(core, me, FIRST_PLAN, first_plan=True))


class InterviewIn(BaseModel):
    answers: dict


@app.post("/setup/interview")
def setup_interview(body: InterviewIn, core: CoreClient = Depends(core_for_caller)) -> dict:
    """The setup interview's answers in; the core's draft of the logins, income, bills and budgets out, with the
    budgets arranged by the Planner (or the interview's rules when Claude can't help). Nothing is saved: a parent
    confirms in the app."""
    me = core.me()
    if me.role.value != "PARENT":
        raise HTTPException(status_code=403, detail="Only a parent can set up the family")
    try:
        return interview.arrange(core, body.answers)
    except CoreError as e:
        raise HTTPException(status_code=e.status, detail=e.detail)


class CheckIn(BaseModel):
    trigger: str = "MESSAGE"   # SCHEDULE when the core's Sunday job calls; MESSAGE for "Run the check now"


@app.post("/check")
def money_check_now(body: CheckIn | None = None, core: CoreClient = Depends(core_for_caller)) -> dict:
    """The weekly money check: the Planner looks at the family's facts and proposes up to two actions for a parent
    to approve. The core calls this every Sunday morning; a parent can also run it from the app."""
    trigger = body.trigger if body and body.trigger in ("SCHEDULE", "MESSAGE", "EVENT") else "MESSAGE"
    try:
        return money_check.check(core, core.me(), trigger)
    except CoreError as e:
        raise HTTPException(status_code=e.status, detail=e.detail)


# Last, so every route above wins: anything else (/mcp, /family/mcp and its OAuth metadata) goes to the MCP servers
app.mount("/", _mcp_app)
