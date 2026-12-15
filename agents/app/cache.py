"""A small in-memory cache with a time limit (like a Caffeine cache with expireAfterWrite and maximumSize).

Two uses in the agent service:
  * `reading_cache`: Claude's answers to the reading steps (`Llm.ask`), keyed by a hash of the exact model,
    instructions, words and schema. Same input, same typed draft, so a repeat ("wireless headphones" again, the same
    rule, the same statement) costs no tokens and no wait. Only good answers are kept, never a fallback.
  * `answer_cache`: a member's whole Ask answer for a few seconds, keyed by the member and their exact words. It
    catches a double tap or a resend of the same question. It is short on purpose: the family's numbers can change
    at any moment (a parent approves, a statement is uploaded), and a stale answer about money is worse than a slow one.
    Answers that saved a draft or logged something are never kept.

One process, no Redis: the agent service is one container. A restart empties both, which is fine.
"""

import hashlib
import json
import threading
import time
from collections import OrderedDict
from typing import Any


class TtlCache:
    def __init__(self, ttl_s: float, max_items: int = 500):
        self.ttl_s, self.max_items = ttl_s, max_items
        self._items: OrderedDict[str, tuple[float, Any]] = OrderedDict()
        self._lock = threading.Lock()
        self.hits = self.misses = 0

    def get(self, key: str) -> Any | None:
        if self.ttl_s <= 0:
            return None
        with self._lock:
            found = self._items.get(key)
            if found is None or found[0] < time.monotonic():
                self._items.pop(key, None)
                self.misses += 1
                return None
            self._items.move_to_end(key)
            self.hits += 1
            return found[1]

    def put(self, key: str, value: Any) -> None:
        if self.ttl_s <= 0:
            return
        with self._lock:
            self._items[key] = (time.monotonic() + self.ttl_s, value)
            self._items.move_to_end(key)
            while len(self._items) > self.max_items:
                self._items.popitem(last=False)

    def drop_prefix(self, prefix: str) -> None:
        with self._lock:
            for k in [k for k in self._items if k.startswith(prefix)]:
                del self._items[k]

    def clear(self) -> None:
        with self._lock:
            self._items.clear()
            self.hits = self.misses = 0


def key_of(*parts: Any) -> str:
    """A stable hash of anything JSON can write (sorted keys, so dict order doesn't matter)."""
    raw = json.dumps(parts, sort_keys=True, default=str, ensure_ascii=False)
    return hashlib.sha256(raw.encode()).hexdigest()
