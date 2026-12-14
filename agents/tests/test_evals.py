"""The eval cases (evals/cases.json) run in CI with the rule-based readers, so a change that makes the agents
read people's words worse fails the build. The bar is below 100% on purpose: the known misses stay in the cases
as evidence of what the rule-based readers still get wrong (see docs/test-results.md)."""

from evals.run import report, run


def test_rule_based_readers_stay_above_the_bar():
    rows = run(use_llm=False)
    right = sum(r.ok for r in rows)
    assert len(rows) >= 40
    assert right / len(rows) >= 0.93, report(rows, "")


def test_every_routing_case_is_right():
    rows = [r for r in run(use_llm=False) if r.task == "Pick the right agent"]
    assert all(r.ok for r in rows), [r.text for r in rows if not r.ok]
