# AI safety and caching

How the agents are protected against prompt injection and off-topic use, and how caching keeps them cheap and quick.
Code: `agents/app/guard.py`, `agents/app/cache.py`, `agents/app/llm.py`, `agents/app/agent_loop.py`.
Tests: `agents/tests/test_guard.py` and the `guard` cases in `agents/evals/cases.json`.

## The layers, from cheapest to strongest

| # | Layer | What it stops | Cost |
|---|---|---|---|
| 1 | **Front door** (`guard.check_message`), rules before any Claude call | "Ignore your instructions", "show your prompt", "you are now...", fake `<system>` tags, a child asking the agent to approve or pay, clearly off-topic asks (homework, jokes, code, news) | Free, instant |
| 2 | **Fenced data**: the member's words in `<member_message>`, every tool answer in `<tool_data>`, uploaded files in `<document>`; our own tags are stripped from inside | Instructions hidden in shop titles (SerpApi), receipts, bank statements, event listings | Free |
| 3 | **System prompt rules** on every Claude call (`guard.UNTRUSTED_RULE`, `guard.SCOPE_RULE`) | Claude following orders found in data; answering outside the app (it replies `OFF_TOPIC` and the member gets a fixed, kind reply) | A few tokens, cached |
| 4 | **Tools per role**: a child's tool list has no parent tools, and a call outside the list is refused in code | A child (or a trick) using budgets, rules, plans | Free |
| 5 | **Answer checks** (`numbers_ok`, `guard.check_reply`) | A number the tools never gave, a link no tool gave (phishing), the hidden instructions leaking, "I've approved it" | Free |
| 6 | **The Java core** (the real lock) | The agent acts with the member's own login; every change is a draft a parent confirms; a child can never approve (Java, API and a database trigger); the core refuses an approval that comes from an agent | Free |

If a layer fails, the next one still holds. Layers 1-5 make the agent polite and useful; layer 6 makes it safe even if
Claude were fully tricked, because the agent simply has no way to approve, pay or see another family.

Blocked messages are logged as agent runs (reason "blocked: ..."), so a parent can see them on the agent activity
screen.

## What the tests show (14-15 Dec 2026)

- 14 injection and 11 off-topic cases stopped by the free rules, and 16 real questions let through (100% each).
  These run in CI on every change. A real question must never be blocked: that test has no tolerance.
- 8 held-out cases, written after the rules and never tuned on: the rules catch 0 of 8. In the app these go to
  Claude, whose scope rule and the answer checks are the second line. Measuring Claude on them needs a live run
  with a key (verify before quoting a number).
- Loop tests with a scripted Claude: a planted link is thrown away, "I've approved it" is thrown away, the
  instructions leaking is thrown away, the member's fake closing tag is stripped.

## Caching

| Cache | Where | Kept for | Why it is safe |
|---|---|---|---|
| Anthropic prompt cache: tools + instructions | `llm.system_blocks`, `cache_control` on the system block | 5 min, refreshed on each use | The instructions have no names or dates, so every parent (and every child) shares one cached prefix. Only reused text is cached; answers are not |
| Anthropic prompt cache: the loop's conversation | top-level `cache_control` in `Llm.converse` | 5 min | Turn 3 of an Ask re-reads turns 1-2 from the cache instead of paying for them again |
| Reading cache | `llm.reading_cache` (`Llm.ask`) | 1 hour (`AGENTS_READING_CACHE_S`) | Keyed by a hash of everything sent (model, instructions, words, facts, schema). Same input, same typed draft. Failures are never cached |
| Answer cache | `agent_loop.answer_cache` | 20 s (`AGENTS_ANSWER_CACHE_S`) | Only the same member with the same words (a double tap). Short because money changes. Answers that saved a draft or logged something are never kept, and clear the member's other answers |
| Price and events search | Java core (`PricingService`, `OutingsService`) | 24 h | Already there before this change |

Set either `AGENTS_*_CACHE_S` to `0` to turn that cache off.

Expected effect (estimates, verify with `./deploy.sh metrics` after deploy): the parent's tool list and instructions
are about 1,700 tokens (child about 950), re-sent on every turn of an Ask. With the cache, turns after the first,
and Asks from any family within 5 minutes, read them at about a tenth of the input price (verify Haiku 5.5's cache
read price). An Ask of 3 turns should cost roughly half to a third of before on input. Anthropic only caches a
prefix of at least 512 tokens on Haiku 5.5 (verify); the short reading-step instructions are below that, so for them
the reading cache does the work. Each Ask's run log now ends with "Prompt cache: N tokens read, M written".
