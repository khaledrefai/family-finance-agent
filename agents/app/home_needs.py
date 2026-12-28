"""Home needs and this week's groceries in Chat (the Shopper's side of buying).

A parent asks in words: "what home needs can we buy now?", "put off a new mattress for 900", "buy the bed sheets",
"order this week's groceries". This agent only reads the words: which need, its name and the estimate as typed. The
core does the rest: what is free until pay day and which needs fit (GET /api/home-needs), the price search, the grocery
prices. The reply says the core's facts.

Buying itself is never done from Chat. The app places a demo order (no real shop order, no real money) only when the
parent taps "Buy it for me" on the Home needs or This week's groceries screen, and the core refuses an order an agent
sends. So "buy the bed sheets" finds the best price and says where to tap.
"""

import re

from .core_client import CoreClient, CoreError, Me
from .gatekeeper import amount_in

_NEEDS = re.compile(r"\b(home needs?|house needs?|put (it |that |them )?off|postponed?|waiting list|"
                    r"things? (we|i) put off|for the home|for the house)\b", re.I)
_GROCERIES = re.compile(r"\b(buy|order|get|shop for|price|prices|cheapest)\b.*\bgrocer(y|ies)\b|"
                        r"\bgrocer(y|ies)\b.*\b(order|buy|cheapest|best price|prices?)\b", re.I)
_ADD = re.compile(r"\b(add|put|save|keep|park)\b.*\b(home needs?|list|later)\b|\bput off\b|\bpostpone\b", re.I)
_BUY = re.compile(r"\b(buy|order|purchase|get)\b", re.I)

_LEAD = re.compile(r"^(please\s+)?(can you\s+|could you\s+)?(we put off|we postponed|put off|postpone|add|put|save|"
                   r"keep|park)\s+", re.I)
_TAIL = re.compile(r"\s+(to|on|onto|in)\s+(the\s+|our\s+|my\s+)?(home needs?|list|waiting list)(\s+list)?"
                   r"|\s+for later|\s+till next month|\s+until next month|\s+(off|later)$", re.I)
_PRICE = re.compile(r"\s*(for|at|about|around|costs?|costing)?\s*(aed|dhs?|dirhams?)?\s*\d[\d,]*(\.\d{1,2})?\s*"
                    r"(aed|dhs?|dirhams?)?\b", re.I)
_ARTICLE = re.compile(r"^(a|an|the|our|some)\s+", re.I)

HOW_TO_BUY = ("To buy it, open Plan, Home needs and tap Buy it for me. It is a demo order: no real shop order "
              "and no real money, and the payment shows in your budgets.")
HOW_TO_BUY_GROCERIES = ("To buy them, open Plan, This week's groceries and tap Buy it for me. It is a demo order: "
                        "no real shop order and no real money.")


def is_home_needs_question(text: str) -> bool:
    return bool(_NEEDS.search(text))


def is_groceries_buy(text: str) -> bool:
    return bool(_GROCERIES.search(text))


def read_new_need(text: str) -> tuple[str, str | None]:
    """'put off a new mattress for 900' -> ('New mattress', '900'). The estimate stays text; the core parses it."""
    estimate = amount_in(text) or _bare_amount(text)
    name = text.strip().rstrip(".?!")
    name = _LEAD.sub("", name)
    name = _TAIL.sub("", name)
    name = _PRICE.sub(" ", name) if estimate else name
    name = re.sub(r"\s+", " ", name).strip(" ,")
    while _ARTICLE.match(name):
        name = _ARTICLE.sub("", name, count=1)
    name = name[:120]
    return (name[:1].upper() + name[1:] if name else ""), estimate


def _bare_amount(text: str) -> str | None:
    m = re.search(r"\b(for|about|around|costs?)\s+(\d[\d,]*(\.\d{1,2})?)\b", text, re.I)
    return m.group(2).replace(",", "") if m else None


def _match(text: str, waiting: list[dict]) -> dict | None:
    """The waiting need the words name: every word of its name in the text, or the most words of it."""
    words = set(re.findall(r"[a-z0-9]+", text.lower()))
    best, score = None, 0
    for n in waiting:
        name = [w for w in re.findall(r"[a-z0-9]+", n["name"].lower()) if len(w) > 2 and w not in {"for", "the", "and"}]
        hit = sum(1 for w in name if w in words or w.rstrip("s") in words or w + "s" in words)
        if name and hit > score:
            best, score = n, hit
    return best


_FIT = {"FITS": "fits now", "TIGHT": "fits, just", "WAIT": "waits", "NO_PRICE": "has no price yet"}


def _line(n: dict) -> str:
    price = n.get("price")
    where = f" at {n['bestStore']}" if n.get("best") and n.get("bestStore") else ""
    since = f", waiting since {n['waitingSince']}" if n.get("waitingSince") else ""
    return f"{n['name']}: {price['text'] + where if price else 'no price yet'}, {_FIT.get(n.get('fit') or '', 'waits')}{since}."


def board_words(board: dict) -> str:
    lines = list(board["facts"][:3])
    for n in board["waiting"][:8]:
        lines.append(_line(n))
    return " ".join(lines)


def handle(core: CoreClient, me: Me, text: str) -> str:
    if me.role.value != "PARENT":
        return "The home needs list is for parents. Tell me what you'd like and I'll find the best price."
    run_id = core.open_run("SHOPPER", text)
    run = core.in_run(run_id)
    try:
        if is_groceries_buy(text) and not is_home_needs_question(text):
            reply = groceries(run)
        elif _ADD.search(text) and not _BUY.search(text):
            name, estimate = read_new_need(text)
            if not name:
                reply = "What should I put on the home needs list? Say it with a rough price, like \"a new mattress for 900\"."
            else:
                board = run.add_home_need(name, estimate)
                added = next((n for n in board["waiting"] if n["name"].lower() == name.lower()), None)
                reply = f"Added {name} to home needs." + (f" {_line(added)}" if added else "") + " " + board["facts"][0]
        else:
            board = run.home_needs()
            need = _match(text, board["waiting"]) if _BUY.search(text) else None
            if need is None:
                reply = board_words(board) + (" " + HOW_TO_BUY if board["waiting"] else "")
            else:
                priced = run.home_need_prices(need["id"])
                c = priced["comparison"]
                after = next((n for n in priced["board"]["waiting"] if n["id"] == need["id"]), need)
                found = " ".join(c["facts"][:2])
                reply = (f"{found} {after['name']} {_FIT.get(after.get('fit') or '', 'waits')} with what is free until "
                         f"pay day. {HOW_TO_BUY}")
        core.finish_run(run_id, True, reply, None, False, None, 0, None, None)
        return reply
    except CoreError as e:
        core.finish_run(run_id, False, e.detail, None, False, None, 0, None, None)
        return f"I couldn't do that. {e.detail}."


def groceries(core: CoreClient) -> str:
    try:
        p = core.grocery_prices([])
    except CoreError as e:
        return f"I couldn't price the groceries. {e.detail}."
    return " ".join(p["facts"][:4]) + " " + HOW_TO_BUY_GROCERIES
