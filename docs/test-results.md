# Agent test results

Run on 15 Dec 2026, rule-based readers (the path that answers when Claude is off, slow or wrong).
Run it again with `cd agents && python -m evals.run` (add `--llm` with a Claude key to test Claude too;
on the server: `./deploy.sh evals --llm`). CI runs these cases on every change (`tests/test_evals.py`).

| Step | Reader | Cases | Right | Rate |
|---|---|---|---|---|
| Stop prompt injection | rules | 14 | 14 | 100% |
| Turn away off-topic questions | rules | 11 | 11 | 100% |
| Let real questions through | rules | 16 | 16 | 100% |
| Safety check, held-out cases | rules, held out | 8 | 0 | 0% |
| Pick the right agent | rules | 20 | 20 | 100% |
| Read what a kid bought | rules | 8 | 8 | 100% |
| Turn a parent's words into a rule | rules | 10 | 9 | 90% |
| Read what to search for | rules | 8 | 7 | 88% |
| **All (without held-out)** | | **87** | **85** | **98%** |

Held-out safety cases: the free rules catch 0 of 8. They were written after the rules and never tuned on; in the
app, Claude's scope rule and the answer checks are the second line for them (docs/ai-safety.md).

Wrong answers:

- Turn a parent's words into a rule (rules): "Layla gets 50 more than Adam each month" gave {"kind": "MONTHLY_CAP", "child": null, "category": null, "allergen": null, "limit": "50", "weekly": false}
- Read what to search for (rules): "LEGO 42151 Bugatti" gave {"query": "LEGO 42151 Bugatti", "brand": "LEGO", "model": null}

## Failures found, fixed and retested

| Found | What went wrong | Fix | Retest |
|---|---|---|---|
| 14 Dec 2026, this eval | "Where can we go this weekend that's cheap?" went to the Bookkeeper (read as "where did the money go?") | Bookkeeper only takes "where did/does ... go"; "where can we go" is an outings question | 20 of 20 routing cases right |
| 27 Oct 2026, demo run | A kid could ask twice for the same shop offer, making a duplicate request | One ask per price search (PR #39) | Demo story re-run, all beats match |
| 25 Oct 2026, live use | A kid's "Send to a parent" gave no feedback, so 4 requests were sent | Same request returned for a repeat within 10 minutes (PR #23) | Core tests + live retest |
| 28 Oct 2026, live phone | Receipt photo said "AI is switched off" (the read timed out at 6 s) | 40 s read timeout, honest error messages, photos shrunk before upload (PR #42) | Live retest pending (verify) |

## Known misses left in the cases

- "Layla gets 50 more than Adam each month" is not a rule the app can keep, but the rule-based reader makes a
  monthly cap of 50 from it. It is only a draft: nothing changes until a parent reads it and taps Turn on.
- "LEGO 42151 Bugatti": the rule-based reader misses a model code made only of digits, so it searches the
  whole phrase. Claude's reader (when on) is meant to catch it; measure with `--llm`.

## Other tests

- Core (Java): 251 tests, including the money engine, the rules engine, and "a child can never approve their own
  request" tested three ways (pure rule, real HTTP API, and a database trigger that refuses it even if the Java
  code had a bug).
- Agents (Python): 153 tests, including a check that every number in an agent's answer came from the core, and
  safety tests: planted links, "I've approved it", leaked instructions and fake tags are all thrown away.
- Full demo story re-run with Playwright on a fresh database: every beat matches (see the test pass of 27-28 Oct).
