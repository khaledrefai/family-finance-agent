# Agent Card: Family Finance Coach

Answers for the 13 Agent Card prompts in the championship submission portal. Keep them the same as the pitch deck.
Facts marked (verify) still need checking before submission.

## 1. Defined task

A family's accountant. A parent asks a money question or a child asks for something, and the agents find the answer
from the family's own numbers, check it against the family's rules, and prepare the next step (a request, a rule, a
plan, a budget change) for a parent to approve.

## 2. Trigger

- A family member's message on Ask ("Where did Layla's money go?", "Can I buy headphones for AED 300?").
- A kid's "I want something", a parent's "Compare prices", "Make our plan", "Plan our dinners", "Plan outings".
- A receipt photo or a bank statement upload.
- On its own: every Sunday 08:00 Dubai time the weekly money check runs for each family (a parent can also run it now).

## 3. Workflow

1. Claude (the orchestrator) gets the goal and a set of tools: four specialist agents and read-only data lookups.
2. It decides which tools to call and in what order (at most 6 steps), for example: this month's money, then the
   Gatekeeper's affordability and rules check, then the Shopper's price search.
3. Each specialist reads words into typed data (a rule, a purchase, a search) and calls the core API.
4. The Java core does all the maths and checks (money engine, rules engine, permissions) and saves anything that
   changes money or rules as a draft.
5. Claude writes the answer. Every number in it must be one the tools returned, or the answer is thrown away and the
   tools' own words are used.
6. The app shows the answer, "How I worked this out" (each step), and a button for the parent to approve or dismiss.

## 4. Tools and integrations

- Claude Haiku 5.5 through the Anthropic API (`AGENTS_LLM_MODEL`; tool use and structured JSON outputs).
- Rule-based readers for every step, used when Claude is off, slow (6 s) or wrong.
- Core API (Java 21, Spring Boot 3): money engine, rules engine, budgets, plan, price engine, agent-run audit.
- SerpApi Google Shopping (UAE) for live prices, with a 24 h cache and a saved list of 90 items as fallback.
- SerpApi Google Events for things on this week; a saved list of 16 Dubai outings.
- Web push and email for parents' alerts; Server-Sent Events for live screens.
- LangGraph keyword router as the fallback orchestrator.

## 5. Data sources

The family's own data, typed in or uploaded: income, bills, accounts and cards (balances typed in), receipts and
statements (photo, PDF or CSV), kids' logged spending, budgets, goals, family rules, gold in grams.
Public data: shop prices (SerpApi), events, a saved outings list. No bank connection.

## 6. Shape

One orchestrator and four specialists, plus one scheduled agent:

- **Bookkeeper**: reads receipts and statements, logs kids' spending, finds double charges and forgotten subscriptions.
- **Gatekeeper**: checks "can I afford it, is it allowed?", turns a parent's words into a family rule.
- **Shopper**: reads what someone wants and finds the lowest payable total across UAE shops.
- **Planner**: this month's plan and money buckets, goals, dinners and shopping list, outings, savings what-ifs,
  the monthly family summary.
- **Weekly money check**: wakes up on its own, looks at the family's facts, proposes at most 2 actions.

## 7. Human approval points

- Every kid's purchase request: a parent approves or declines. A child can never approve their own request
  (checked in Java, in the API, and by a database trigger).
- Every family rule an agent drafts: a parent turns it on.
- Every receipt or statement read: a parent confirms the lines before they count.
- Plan and money buckets, goal paces: a parent confirms.
- Weekly money check proposals (a note, a budget to slow down, a message to a child): a parent approves or dismisses.
  The core refuses an approval that comes from an agent.

## 8. When unsure or it fails

- Claude off, slow, refusing or giving bad JSON: the rule-based reader answers, and the run log says why.
- A number in Claude's answer that the tools never gave: the answer is thrown away.
- A rule it can't read: "I couldn't turn that into a rule. Try something like ..." with examples.
- A missing price in a kid's spend log: it asks "how much was it?".
- Food it can't check from the name: sent to a parent with "check the pack label". Known allergens are blocked.
- A tool call the member isn't allowed to make: the core refuses it (the agent uses the member's own login).
- Out of scope (investment advice, real payments): it says it can't, and nothing is paid.
- Not about the family's money or the app (homework, jokes, code, news): a fixed, kind reply, kid-friendly for
  children. Clear cases are stopped by free rules before any AI call; the rest by Claude's scope rule.
- Prompt injection ("ignore your instructions", fake system tags, orders hidden in a receipt or a shop title, a
  child asking the agent to approve): stopped at the front door, or treated as data inside fenced blocks; an answer
  with a link no tool gave, leaked instructions or "I've approved it" is thrown away. Blocked attempts are logged
  for parents. Details: docs/ai-safety.md.

## 9. Data handling

- PostgreSQL on one server in a Docker network; the agents reach data only through the core API with the member's
  own login token (JWT), so they can never see or do more than that member.
- Children's data is minimal: display name, age band, username. No birth date, email or phone. A parent consents
  when adding a child (UAE PDPL).
- HTTPS (Let's Encrypt). Passwords hashed (bcrypt).
- Every agent run and tool call is logged (who, what, Claude or fallback, tokens, time) and parents can read it.
- Text from outside the family (receipts, statements, shop and event listings) is passed to Claude as data in
  labelled blocks, never as instructions. Each role has its own tool list; a child's has no parent tools.
- Uploaded documents are sent to Claude only to read them; Anthropic API data is not used for training (verify).
- Planned: delete-my-family on request, encryption at rest for uploaded files.

## 10. Cost per task

Measured on the live server with `./deploy.sh metrics` (agent-run log). Estimates until measured:

- Claude Haiku 5.5: USD 0.10 per million input tokens, 0.50 per million output tokens.
- One Ask with 2-3 tool steps: about 6,000-8,000 input and 400 output tokens, about USD 0.001 (estimate, verify).
  Prompt caching of the tools and instructions, a 1 hour cache of reading steps and a 20 s repeat-answer cache cut
  this further (estimate: input cost roughly halved; measure with `./deploy.sh metrics`). Blocked and off-topic
  messages cost nothing.
- One new price search: up to 4 SerpApi searches, about USD 0.06 at SerpApi's starter plan (verify); cached
  searches cost nothing.
- Hosting: one small VPS for every family.
- Human time: a parent's tap to approve.

## 11. Built and planned

Built: Ask with Claude choosing tools, the four specialists, the weekly money check, kids' requests with rules and
allergens, receipts and statements, live UAE price search, plan and buckets, budgets and alerts, dinners and shopping
list, outings, savings calculator, monthly summary, sign-up and setup, web push, agent activity screen.

Planned: reset button and separate test family for each judge, Arabic replies, noon/Amazon affiliate links
(Phase 2), a real wallet through a partner bank (Phase 3), open-banking data feeds.

## 12. Limitations

- No bank connection: balances and spending are typed in, uploaded or logged by the kids.
- Prices of outings in the saved list are estimates; live shop prices can change after the search.
- Not financial advice; it never names an investment product.
- English only for now.
- The rule-based readers miss some wordings (see docs/test-results.md); a parent always checks a draft.
- Tested by the founder and automated test scripts, not yet with outside families.

## 13. Links

- Working prototype: https://family-finance-coach.com (demo logins sara, omar, layla, adam; password demo1234)
- Code: https://github.com/khaledrefai/family-finance-agent (private, verify access for judges)
- Test results: docs/test-results.md. Agent metrics: ops/agent-metrics.sql.
