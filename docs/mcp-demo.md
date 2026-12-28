# The demo family in Claude and ChatGPT (MCP)

Address: **https://www.family-finance-coach.com/mcp**

This lets someone ask Claude or ChatGPT about the **demo family** (Sara, Omar, Layla 13, Adam 9; sample data).
The app's money engine still works out every amount. Claude or ChatGPT only puts the answer into words.

## What it can do (read-only)

| Tool | Answers |
|---|---|
| `family_overview` | "How are we doing this month?": money you have, owed on cards, spent vs budgets, saved, the next thing to do |
| `budgets_this_month` | "What's left in groceries?": each budget's limit, spent, left, over and pace |
| `bills_and_pay_day` | "Which bills are due?": upcoming bills, next pay day, money free until then |
| `can_we_afford` | "Can we afford a AED 400 bike?": the same check the app runs before a purchase |
| `savings_goals` | Goals, saved so far and when each is full |
| `kids_requests` | What Layla and Adam have asked to buy |
| `month_summary` | The month summary (this month, or `YYYY-MM`) |

Nothing can be recorded, approved or changed from here. Kids' requests are approved in the app only.

## Safety

- **Demo family only.** The server logs in as the demo parent (`omar`) and refuses to answer if that login turns out
  to belong to any other family or to a child (`agents/app/mcp_demo.py`).
- **No sign-in.** Anyone with the address can read the sample data, just as anyone can use the demo logins
  on the website. No real family's data is reachable this way.
- **Read-only.** Every tool is marked read-only. The only POST it makes is the affordability check, which saves nothing.
- At most 120 tool calls a minute in total.
- Switch it off with `AGENTS_MCP_DEMO=off` in the VPS `.env`, then redeploy.
- Whatever the tools return goes to Anthropic or OpenAI, under the account of the person who is asking.

## Connect it

**Claude** (any plan; Free allows one custom connector): open **Customize > Connectors** (on the web, claude.ai),
click **Add custom connector**, give it a name ("Family Finance Coach demo"), and paste the address above.
If it asks how to sign in, pick **No sign-in**, and leave any OAuth client fields empty. In a chat, turn it on from
**+ > Connectors**, then ask "How is the demo family doing this month?".

**ChatGPT** (web only; which plans allow custom apps is still to be checked): open **Settings > Apps** (called
Connectors in some versions), then **Advanced settings** and turn on **Developer mode**. Then **Create app**, paste the
address above, and pick **No authentication**. Start a chat and choose the app from the **+** menu.

The exact menu names change often, so check the current help pages:
[Claude](https://claude.com/docs/connectors/custom/remote-mcp) and
[OpenAI](https://developers.openai.com/api/docs/guides/developer-mode).

## Later: real families

A version for real families needs OAuth sign-in (parents only, family-scoped tokens, Disconnect in Family settings)
before any real data is served. That is planned for after the championship.
