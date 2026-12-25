"""The setup interview's Planner step against a fake core and a fake Claude."""

import json

import httpx

from app import llm as llm_module
from app.core_client import CoreClient
from app.interview import arrange
from app.llm import Llm
from tests.test_planner import FakeAnthropic

ANSWERS = {"parents": [{"name": "Huda"}], "children": [{"name": "Mariam", "age": 12, "inSchool": True}],
           "car": False, "notes": "We also pay 300 a month for the gym and insurance of 2,400 a year."}


def draft(levels=None, reasons=None):
    lv = {"GROCERIES": "USUAL", "TRANSPORT": "LOW", "EATING_OUT": "USUAL", "ENTERTAINMENT": "USUAL"}
    lv.update(levels or {})
    return {"draft": {"people": [{"key": "parent-0", "role": "PARENT", "age": None},
                                 {"key": "child-0", "role": "CHILD", "age": 12}],
                      "income": {"minor": 2_000_000}, "billsMonthly": {"minor": 800_000}, "levels": lv,
                      "reasons": reasons or {}},
            "usernames": {"child-0": "mariam.nasser"}, "byPlanner": bool(levels)}


class Core:
    def __init__(self):
        self.drafts: list[dict] = []
        self.finished: list[dict] = []

    def handler(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/api/agent-runs":
            return httpx.Response(201, json={"id": "00000000-0000-0000-0000-00000000aaaa"})
        if path.endswith("/finish"):
            self.finished.append(json.loads(request.content))
            return httpx.Response(204)
        if path == "/api/setup/interview/draft":
            body = json.loads(request.content)
            self.drafts.append(body)
            return httpx.Response(200, json=draft(body.get("levels"), body.get("reasons")))
        return httpx.Response(404, json={"detail": "not here"})

    def client(self) -> CoreClient:
        return CoreClient("t", "http://core", httpx.MockTransport(self.handler))


def test_without_claude_the_rules_arrange_the_budgets(monkeypatch):
    monkeypatch.setattr(llm_module.settings, "llm", "off")
    core = Core()
    out = arrange(core.client(), ANSWERS)
    assert len(core.drafts) == 1 and "levels" not in core.drafts[0]
    assert out["byPlanner"] is False
    assert out["readFromNote"] == []
    assert "from your answers" in out["words"]
    assert core.finished[0]["status"] == "SUCCEEDED"


class Two(FakeAnthropic):
    """First call reads the note, second picks the levels."""

    def __init__(self, extras, levels):
        super().__init__()
        self.answers = [extras, levels]

    def _create(self, **kwargs):
        self.data = self.answers[len(self.calls)]
        return super()._create(**kwargs)


def test_claude_reads_the_note_and_picks_levels_without_numbers(monkeypatch):
    monkeypatch.setattr(llm_module.settings, "llm", "on")
    fake = Two({"bills": [{"name": "Gym", "kind": "SUBSCRIPTION", "amount": "300", "frequency": "MONTHLY"},
                          {"name": "Insurance", "kind": "INSURANCE", "amount": "2,400", "frequency": "YEARLY"},
                          {"name": "Made up", "kind": "OTHER", "amount": "999", "frequency": "MONTHLY"}]},
               {"levels": {"GROCERIES": "USUAL", "TRANSPORT": "LOW", "EATING_OUT": "LOW", "ENTERTAINMENT": "HIGH"},
                "reasons": {"GROCERIES": "Food for three", "TRANSPORT": "Metro and taxis, no car",
                            "EATING_OUT": "Mostly home cooking", "ENTERTAINMENT": "Weekend outings with Mariam"},
                "summary": "I kept eating out low so Mariam's outings get more room."})
    core = Core()
    out = arrange(core.client(), ANSWERS, Llm(fake))
    assert [b["name"] for b in out["readFromNote"]] == ["Gym", "Insurance"]  # 999 is not in the note
    assert len(out["answers"]["extras"]) == 2
    assert core.drafts[1]["levels"]["ENTERTAINMENT"] == "HIGH"
    assert out["byPlanner"] is True
    assert out["words"].startswith("I kept eating out low")
    # Claude never saw the sums
    assert "20000" not in fake.calls[1]["messages"][0]["content"]


def test_words_with_a_number_fall_back_to_the_rules(monkeypatch):
    monkeypatch.setattr(llm_module.settings, "llm", "on")
    fake = FakeAnthropic({"levels": {b: "HIGH" for b in ["GROCERIES", "TRANSPORT", "EATING_OUT", "ENTERTAINMENT"]},
                          "reasons": {"GROCERIES": "AED 3,000 is plenty"}, "summary": "ok"})
    core = Core()
    out = arrange(core.client(), {**ANSWERS, "notes": ""}, Llm(fake))
    assert len(core.drafts) == 1
    assert out["byPlanner"] is False
