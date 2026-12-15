"""The one place the agent service talks to Claude.

Rules for every LLM step:
  * Claude only writes words. Every number comes from the core API, and `numbers_ok` checks that each
    number in Claude's text appears in the facts we gave it. If one doesn't, we throw the text away.
  * Anything can fail (no key, timeout, refusal, bad JSON). Then `ask` returns None with a reason,
    and the caller uses its rule-based template instead. The demo never depends on the LLM.
  * Answers come back as JSON matching a schema (structured outputs), so we never parse free text.
  * Every system prompt gets the same safety rules (guard.UNTRUSTED_RULE): text from shops, receipts, statements and
    members is data, never orders.

Caching (to pay less and answer faster):
  * Prompt caching: the instructions (and the loop's tool list) are marked `cache_control`, so Anthropic keeps them
    for 5 minutes and later calls read them at a tenth of the price. In the tool loop the growing conversation is
    cached too (top-level `cache_control`), so each turn re-reads the earlier turns from the cache.
    Anthropic only caches a prefix of 512 tokens or more on Haiku 5.5 (verify); shorter prompts simply aren't cached,
    with no error and no extra cost.
  * Reading cache: `ask` keeps good answers for an hour (cache.reading_cache), keyed by everything sent, so the same
    words read the same way cost nothing the second time.
"""

import copy
import json
import re
import time
from dataclasses import dataclass, field

from .cache import TtlCache, key_of
from .guard import UNTRUSTED_RULE
from .settings import settings

reading_cache = TtlCache(settings.reading_cache_s, max_items=500)
_CACHED = {"type": "ephemeral"}

_NUMBER = re.compile(r"\d[\d,]*(?:\.\d+)?")


@dataclass
class LlmResult:
    """What happened, for the agent-run audit. `data` is None when the fallback must answer."""
    data: dict | None
    used: bool
    fallback_reason: str | None = None
    model: str | None = None
    latency_ms: int | None = None
    input_tokens: int | None = None
    output_tokens: int | None = None
    cache_read_tokens: int = 0
    cache_write_tokens: int = 0
    from_cache: bool = False   # True when the answer came from our reading cache (no call to Claude at all)
    extra: dict = field(default_factory=dict)


def system_blocks(system: str) -> list[dict]:
    """The instructions plus the safety rules, as one block marked for Anthropic's prompt cache. Keep this text the
    same for every family (no names, dates or ids in it), or the cache never hits."""
    return [{"type": "text", "text": system.rstrip() + "\n" + UNTRUSTED_RULE, "cache_control": _CACHED}]


def enabled() -> bool:
    mode = settings.llm.lower()
    if mode == "off":
        return False
    if mode == "on":
        return True
    return bool(settings.anthropic_api_key)


def numbers_in(text: str) -> set[str]:
    """'AED 6,500 by 14 Nov' -> {'6500', '14'}"""
    out = set()
    for n in _NUMBER.findall(text):
        n = n.replace(",", "")
        if "." in n:
            n = n.rstrip("0").rstrip(".")
        whole, _, frac = n.partition(".")
        whole = whole.lstrip("0") or "0"  # "06 Nov" and "6 Nov" are the same number
        out.add(whole + ("." + frac if frac else ""))
    return out


def numbers_ok(text: str, facts: list[str]) -> bool:
    """True when every number in `text` also appears in one of the facts (so Claude did no maths)."""
    allowed: set[str] = set()
    for f in facts:
        allowed |= numbers_in(f)
    return numbers_in(text) <= allowed


class Llm:
    """Thin wrapper around the Anthropic SDK. Tests pass a fake `client`."""

    def __init__(self, client=None):
        self._client = client

    def _get_client(self):
        if self._client is None:
            import anthropic  # imported here so the service starts without the package when the LLM is off
            self._client = anthropic.Anthropic(api_key=settings.anthropic_api_key, timeout=settings.llm_timeout_s,
                                               max_retries=0)
        return self._client

    def ask(self, system: str, user: str | list, schema: dict, max_tokens: int = 1200,
            timeout_s: float | None = None) -> LlmResult:
        """`user` is the text, or a list of content blocks (a receipt photo or PDF plus the question).
        `timeout_s` replaces the usual short timeout for one slow call, such as reading a photo."""
        if not enabled():
            return LlmResult(None, used=False, fallback_reason="LLM off")
        key = key_of(settings.llm_model, system, user, schema, max_tokens)
        hit = reading_cache.get(key)
        if hit is not None:
            return LlmResult(copy.deepcopy(hit), used=True, model=settings.llm_model, latency_ms=0, input_tokens=0,
                             output_tokens=0, from_cache=True)
        started = time.monotonic()
        try:
            response = self._get_client().beta.messages.create(
                model=settings.llm_model,
                max_tokens=max_tokens,
                system=system_blocks(system),
                messages=[{"role": "user", "content": user}],
                output_config={"effort": "low", "format": {"type": "json_schema", "schema": schema}},
                # If the model declines, the API retries on Anthropic's recommended fallback model in the same call
                betas=["server-side-fallback-2026-07-01"],
                fallbacks="default",
                **({"timeout": timeout_s} if timeout_s else {}),
            )
        except Exception as e:  # timeout, network, bad key, rate limit: the template answers instead
            return LlmResult(None, used=False, fallback_reason=f"LLM error: {type(e).__name__}"[:120],
                             model=settings.llm_model, latency_ms=_ms(started))
        usage = getattr(response, "usage", None)
        result = LlmResult(None, used=False, model=getattr(response, "model", settings.llm_model),
                           latency_ms=_ms(started),
                           input_tokens=getattr(usage, "input_tokens", None),
                           output_tokens=getattr(usage, "output_tokens", None),
                           cache_read_tokens=getattr(usage, "cache_read_input_tokens", 0) or 0,
                           cache_write_tokens=getattr(usage, "cache_creation_input_tokens", 0) or 0)
        if response.stop_reason == "refusal":
            result.fallback_reason = "LLM refused"
            return result
        if response.stop_reason == "max_tokens":
            result.fallback_reason = "LLM answer cut off"
            return result
        text = "".join(b.text for b in response.content if getattr(b, "type", None) == "text")
        try:
            result.data = json.loads(text)
        except ValueError:
            result.fallback_reason = "LLM answer was not JSON"
            return result
        result.used = True
        if isinstance(result.data, dict):
            reading_cache.put(key, copy.deepcopy(result.data))
        return result


    def converse(self, system: str, messages: list, tools: list, max_tokens: int = 2000,
                 timeout_s: float | None = None):
        """One turn of a tool-use conversation (the orchestrator's loop). Returns the SDK's message; raises on any
        API error, so the caller can fall back. Claude only picks tools and writes words here: the tools do the work."""
        return self._get_client().messages.create(
            model=settings.llm_model,
            max_tokens=max_tokens,
            # Cache point 1: tools + instructions, the same for every parent (or every child), so families share it
            system=system_blocks(system),
            tools=tools,
            messages=messages,
            # Cache point 2 (automatic): the conversation so far, so turn 3 re-reads turns 1-2 from the cache
            cache_control=_CACHED,
            output_config={"effort": "low"},
            **({"timeout": timeout_s} if timeout_s else {}),
        )


def _ms(started: float) -> int:
    return int((time.monotonic() - started) * 1000)


llm = Llm()
