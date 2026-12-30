"""Settings read from environment variables (see .env.example at the repo root)."""

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="AGENTS_")

    # Where the Spring Boot core API lives. The agent service talks to the database ONLY through it.
    core_url: str = "http://localhost:8080"

    # The LLM step. "off" = always the rule-based fallback (demo-safe, no key needed),
    # "on" = always try Claude, "auto" = try Claude only when an API key is set.
    llm: str = "auto"
    llm_model: str = "claude-haiku-5-5"
    llm_timeout_s: float = 6.0
    # The orchestrator's tool loop (Ask): each Claude turn, and the whole loop with every tool it calls
    llm_loop_turn_timeout_s: float = 15.0
    llm_loop_budget_s: float = 45.0
    llm_loop_max_steps: int = 6
    # Reading a receipt photo or a PDF takes Claude far longer than a chat reply
    llm_read_timeout_s: float = 40.0
    # Caches (seconds; 0 turns one off). Reading cache: Claude's typed reading of the same exact words and facts.
    # Answer cache: the same member asking the same exact thing again (a double tap); short, because money changes.
    reading_cache_s: float = 3600.0
    answer_cache_s: float = 20.0
    # The demo family as an MCP server at /mcp, for Claude and ChatGPT (read-only, demo family only; app/mcp_demo.py).
    # "on" or "off". It logs in as this demo parent; calls per minute are for all callers together.
    mcp_demo: str = "on"
    mcp_demo_user: str = "omar"
    mcp_demo_password: str = "demo1234"
    mcp_demo_per_minute: int = 120

    # Claude and ChatGPT for signed-in members at /family/mcp (app/mcp_family.py); the core is the OAuth server.
    # public_url: the address they reach the app on (the OAuth issuer; must match the core's APP_OAUTH_PUBLIC_URL).
    mcp_family: str = "on"
    mcp_family_per_minute: int = 300
    public_url: str = "https://www.family-finance-coach.com"

    @property
    def mcp_family_on(self) -> bool:
        return self.mcp_family.strip().lower() not in ("off", "false", "0", "no")

    @property
    def mcp_demo_on(self) -> bool:
        return self.mcp_demo.strip().lower() not in ("off", "false", "0", "no")

    anthropic_api_key: str | None = Field(default=None, validation_alias="ANTHROPIC_API_KEY")


settings = Settings()
