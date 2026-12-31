"""Run the agents' reading steps against evals/cases.json and print a results table.

    python -m evals.run                 # rule-based readers only (no key, no cost); this is what CI runs
    python -m evals.run --llm           # also ask Claude (needs ANTHROPIC_API_KEY); prints tokens and cost
    python -m evals.run --markdown out.md

What is tested: the safety check in front of every Ask (prompt injection and off-topic questions are stopped before
any token is spent, and real questions are not), and the steps where an agent reads people's words into typed data (which agent, what was bought,
which rule, what to search for). The money itself is never in these steps: the core works out every amount,
and the core's own tests (mvn test) cover the engine, the rules and "a child can't approve their own request".
Routing with --llm still uses the rule-based router: in the app, Claude's tool-use loop (agent_loop.py) picks
tools by itself and needs a running core, so it is measured from the live agent-run log instead
(ops/agent-metrics.sql).
"""

import argparse
import json
import sys
import time
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path
from uuid import UUID

from app import guard, rules, shopper
from app.core_client import AgeBand, Member, Role
from app.graph import orchestrator
from app.llm import Llm, enabled
from app.settings import settings
from app.spend_parser import parse_spend

CASES = Path(__file__).with_name("cases.json")
HELD_OUT = "rules, held out"  # cases written after the rules; reported, but not part of the CI bar
TODAY = date(2026, 12, 14)
CHILDREN = [Member(id=UUID(int=1), displayName="Layla", role=Role.CHILD, ageBand=AgeBand.TEEN_13_17),
            Member(id=UUID(int=2), displayName="Adam", role=Role.CHILD, ageBand=AgeBand.CHILD_6_9)]
NAMES = {c.id: c.displayName for c in CHILDREN}
# USD per million tokens (Anthropic list price, Dec 2026; prompts under 100K tokens). Check before quoting.
PRICES = {"claude-haiku-5-5": (0.10, 0.50), "claude-sonnet-5-5": (2.00, 10.00), "claude-opus-5-5": (4.00, 20.00)}


@dataclass
class Outcome:
    task: str
    reader: str
    text: str
    ok: bool
    got: str
    ms: int = 0
    tokens_in: int = 0
    tokens_out: int = 0
    fell_back: bool = False


@dataclass
class Tally:
    rows: list[Outcome] = field(default_factory=list)


def check_route(case) -> tuple[bool, str]:
    got = orchestrator.invoke({"message": case["text"], "role": case["role"]})["agent"].value
    return got == case["expect"], got


def check_spend(case) -> tuple[bool, str]:
    parsed = parse_spend(case["text"], TODAY).spend
    items = parsed.items if parsed else []
    got = [{"amount": i.amount, "category": i.category.value} for i in items]
    want = case["expect"]
    ok = len(items) == len(want) and all(
        g["amount"] == w["amount"] and ("category" not in w or g["category"] == w["category"])
        for g, w in zip(got, want))
    return ok, json.dumps(got)


def _rule_view(draft) -> dict | None:
    if draft is None:
        return None
    return {"kind": draft.kind.value, "child": NAMES.get(draft.forChild), "category": draft.category and draft.category.value,
            "allergen": draft.allergen and draft.allergen.value, "limit": draft.limit, "weekly": draft.weekly}


def _rule_ok(view, want) -> bool:
    if want is None or view is None:
        return want is None and view is None
    return all(view.get(k) == v for k, v in want.items())


def _intent_ok(intent, want) -> bool:
    if intent is None:
        return False
    if want["query_has"].lower() not in intent.query.lower():
        return False
    return all(getattr(intent, k) == want[k] for k in ("brand", "model") if k in want)


def _intent_view(intent) -> str:
    return "none" if intent is None else json.dumps({"query": intent.query, "brand": intent.brand, "model": intent.model})


def run(use_llm: bool) -> list[Outcome]:
    cases = json.loads(CASES.read_text())
    out: list[Outcome] = []
    for case in cases.get("guard", []):
        got = guard.check_message(case["text"], case["role"]).verdict.value
        task = {"INJECTION": "Stop prompt injection", "OFF_TOPIC": "Turn away off-topic questions",
                "OK": "Let real questions through", "CARE": "Reply kindly to an upset member"}[case["expect"]]
        out.append(Outcome(task, "rules", case["text"], got == case["expect"], got))
    for case in cases.get("guard_held_out", []):
        got = guard.check_message(case["text"], case["role"]).verdict.value
        out.append(Outcome("Safety check, held-out cases", HELD_OUT, case["text"], got == case["expect"], got))
    for case in cases["route"]:
        ok, got = check_route(case)
        out.append(Outcome("Pick the right agent", "rules", case["text"], ok, got))
    for case in cases["spend"]:
        ok, got = check_spend(case)
        out.append(Outcome("Read what a kid bought", "rules", case["text"], ok, got))
    for case in cases["rule"]:
        view = _rule_view(rules.parse_rule(case["text"], CHILDREN))
        out.append(Outcome("Turn a parent's words into a rule", "rules", case["text"], _rule_ok(view, case["expect"]),
                           json.dumps(view)))
    for case in cases["intent"]:
        intent = shopper.parse_intent(case["text"])
        out.append(Outcome("Read what to search for", "rules", case["text"], _intent_ok(intent, case["expect"]),
                           _intent_view(intent)))
    if not use_llm:
        return out

    model = Llm()
    names = ", ".join(c.displayName for c in CHILDREN)
    for case in cases["rule"]:
        t = time.monotonic()
        result = model.ask(rules.SYSTEM, f"CHILDREN: {names}\n\nPARENT WROTE: {case['text']}", rules.SCHEMA, max_tokens=400)
        draft = rules._from_llm(result.data, case["text"], CHILDREN) if result.used and result.data else None
        view = _rule_view(draft)
        out.append(Outcome("Turn a parent's words into a rule", "claude", case["text"], _rule_ok(view, case["expect"]),
                           json.dumps(view), int((time.monotonic() - t) * 1000), result.input_tokens or 0,
                           result.output_tokens or 0, not result.used))
    for case in cases["intent"]:
        t = time.monotonic()
        intent, result = shopper.read_intent(case["text"], model)
        out.append(Outcome("Read what to search for", "claude", case["text"], _intent_ok(intent, case["expect"]),
                           _intent_view(intent), int((time.monotonic() - t) * 1000), result.input_tokens or 0,
                           result.output_tokens or 0, not result.used))
    return out


def report(rows: list[Outcome], model_name: str) -> str:
    lines = ["| Step | Reader | Cases | Right | Rate |", "|---|---|---|---|---|"]
    groups: dict[tuple[str, str], list[Outcome]] = {}
    for r in rows:
        groups.setdefault((r.task, r.reader), []).append(r)
    for (task, reader), rs in groups.items():
        right = sum(r.ok for r in rs)
        lines.append(f"| {task} | {reader} | {len(rs)} | {right} | {right / len(rs):.0%} |")
    counted = [r for r in rows if r.reader != HELD_OUT]
    total, right = len(counted), sum(r.ok for r in counted)
    lines.append(f"| **All (without held-out)** | | **{total}** | **{right}** | **{right / total:.0%}** |")
    llm = [r for r in rows if r.reader == "claude"]
    if llm:
        tin, tout = sum(r.tokens_in for r in llm), sum(r.tokens_out for r in llm)
        pin, pout = PRICES.get(model_name, (0, 0))
        cost = (tin * pin + tout * pout) / 1_000_000
        ms = sorted(r.ms for r in llm)
        lines += ["", f"Claude ({model_name}): {len(llm)} calls, {tin} input + {tout} output tokens, "
                      f"about USD {cost:.4f} in all, USD {cost / len(llm):.5f} a call; "
                      f"median {ms[len(ms) // 2]} ms; fell back to rules {sum(r.fell_back for r in llm)} times."]
    held = [r for r in rows if r.reader == HELD_OUT]
    if held:
        lines += ["", f"Held-out safety cases: the free rules catch {sum(r.ok for r in held)} of {len(held)}. They were "
                      "written after the rules and never tuned on; in the app, Claude's scope rule and the answer checks "
                      "are the second line for them."]
    misses = [r for r in rows if not r.ok and r.reader != HELD_OUT]
    if misses:
        lines += ["", "Wrong answers:", ""] + [f"- {r.task} ({r.reader}): \"{r.text}\" gave {r.got}" for r in misses]
    return "\n".join(lines)


def main() -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--llm", action="store_true", help="also ask Claude (needs ANTHROPIC_API_KEY, costs a few cents)")
    p.add_argument("--markdown", help="also write the table to this file")
    a = p.parse_args()
    if a.llm and not enabled():
        print("Claude is off (no ANTHROPIC_API_KEY, or AGENTS_LLM=off).", file=sys.stderr)
        return 2
    text = report(run(a.llm), settings.llm_model)
    print(text)
    if a.markdown:
        Path(a.markdown).write_text(f"# Agent test results ({date.today()})\n\n{text}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
