# Claude and ChatGPT (MCP)

There are two connectors:

| Address | Who | Sign-in | Can do |
|---|---|---|---|
| **https://www.family-finance-coach.com/family/mcp** | any member, as themselves | their own app login | read and write, by their role |
| https://www.family-finance-coach.com/mcp | anyone (judges) | none | read the demo family only |

## Signed in: /family/mcp

Each person adds the address as a connector, and Claude or ChatGPT opens the app's **/connect** page. They log in
with their own Family Finance Coach login (the demo logins work too) and press **Allow**. The assistant then acts as
them, with the same roles and checks as the app. It never sees the password.

**Parents** can read the family's money (overview, budgets, bills and pay day, goals, accounts, requests, month
summary, "can we afford it?") and, when they ask: record a payment, undo one, mark a bill paid, give pocket money,
and approve or decline a child's request.

**Children aged 13 to 17** (ChatGPT only, with a parent's permission) can see their wallet, ask a parent to buy
something, and log what they spent. They can never approve anything.

**Under-13s** are told on the connect page to use the app: ChatGPT is for 13 and over, and Claude for 18 and over
([OpenAI terms](https://openai.com/policies/row-terms-of-use/), [Claude](https://support.claude.com/en/articles/15171100-age-assurance-on-claude)).
The core refuses them too, and refuses a teen connecting Claude.

How it is kept safe:

- The core is the OAuth server (`core/.../oauth`): authorization code with PKCE (S256), dynamic client
  registration, 1-hour access tokens, rotating refresh tokens (a connection unused for 60 days signs in again).
  Codes and refresh tokens are stored as hashes. The redirect carries `iss`.
- An assistant's token only reaches the endpoints its tools use (`ConnectedAppFilter`). Logins, passwords, rules,
  settings and money boxes stay app-only.
- **Disconnect**: Family > Claude and ChatGPT lists every connection in the family. A parent can switch any off, and
  it stops at once.
- The connect page can't be put inside another site's frame.
- Switch it off with `AGENTS_MCP_FAMILY=off` in the VPS `.env`, then redeploy.
- What the tools return goes to Anthropic or OpenAI under the person's own account with them.

To connect in **Claude**: Customize > Connectors > Add custom connector, paste the /family/mcp address, and choose to
sign in (leave the OAuth client fields empty: Claude registers itself). In **ChatGPT**: Settings > Apps > Advanced
settings > Developer mode > Create app, paste the address, and pick OAuth.

## No sign-in: the demo family (/mcp)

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
