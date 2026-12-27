"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { aed, api, MemberView, cur, uaeFeatures } from "@/lib/api";
import { advice, BudgetLine, BudgetMonth, CardCheck, core, dayLongMonth, PAYMENT_CATEGORIES, useAccounts, useLive } from "@/lib/live";
import { AccountPicker, Back, CardWarning, Icon, Loading, Masthead } from "../../../ui";
import { useSession } from "../../../use-session";
import { EditPayment } from "./edit-payment";
import { showSaved } from "@/lib/saved";

// Add spending: upload a receipt for anything, or type in a payment that has no receipt
// (a restaurant, a hotel, a taxi). The core stores it with what paid for it (POST /api/payments),
// and before saving, a card payment gets the engine's card check for that amount.
// "Move money" moves it between the family's own boxes (cash out of the bank, a card bill paid from the bank):
// the same call with transferToAccountId, which the core records as a transfer, never as spending.
// The parent picks the budget a payment comes out of from the family's own budgets (GET /api/budgets), with what is
// left in each; kinds of spending no budget covers (a hotel, a debt) are listed under them. Both amounts are the core's.
const AMOUNT = /^\d+(\.\d{1,2})?$/;
const NEW_CASH = "new-cash"; // "Cash at home" for a family that has no cash box yet

// ?edit=<payment id> (from a budget's payments, the statement, Chat or just after adding) opens the edit screen instead
export default function AddSpendingPage() {
  return (
    <Suspense fallback={<Loading />}>
      <AddOrEdit />
    </Suspense>
  );
}

function AddOrEdit() {
  const edit = useSearchParams().get("edit");
  return edit ? <EditPayment key={edit} id={edit} /> : <AddSpending />;
}

function AddSpending() {
  const { me } = useSession("PARENT");
  const [amount, setAmount] = useState("");
  const [category, setCategory] = useState("EATING_OUT");
  const [where, setWhere] = useState("");
  const [date, setDate] = useState("");
  const [paidFrom, setPaidFrom] = useState("visa");
  const [forWhom, setForWhom] = useState("Whole family");
  const [error, setError] = useState<string | null>(null);
  const [added, setAdded] = useState<string | null>(null);
  const [addedId, setAddedId] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const { accounts, live } = useAccounts(!!me);
  const { data: budgets, live: budgetsLive, setData: setBudgets } = useLive<BudgetMonth | null>(() => advice.budgets(), null, !!me);
  const [check, setCheck] = useState<CardCheck | null>(null);
  const [members, setMembers] = useState<MemberView[]>([]);
  const [moving, setMoving] = useState(false);
  const [moveFrom, setMoveFrom] = useState("");
  const [moveTo, setMoveTo] = useState("");
  useEffect(() => {
    if (me) api.members().then(setMembers).catch(() => {});
  }, [me]);
  // Money > Accounts links here with ?move=1; the + button's "Give to charity" with ?category=CHARITY
  useEffect(() => {
    const q = new URLSearchParams(window.location.search);
    if (q.get("move") === "1") setMoving(true);
    const preset = q.get("category");
    if (preset && PAYMENT_CATEGORIES.some((c) => c.key === preset)) setCategory(preset);
  }, []);
  // A move starts from the bank into cash at home, the most common one. A family with no cash box yet still sees
  // "Cash at home" to move into: it is made (empty) when the move is saved.
  const movable = accounts.filter((a) => a.kind !== "CREDIT_CARD");
  const hasCash = accounts.some((a) => a.kind === "CASH");
  const targets = hasCash || !live ? accounts : [...accounts, { id: NEW_CASH, label: "Cash at home", last4: undefined }];
  useEffect(() => {
    if (!live) return;
    if (!movable.some((a) => a.id === moveFrom)) setMoveFrom((movable.find((a) => a.kind === "BANK" && !a.savings) ?? movable.find((a) => a.kind === "BANK") ?? movable[0])?.id ?? "");
  }, [live, movable, moveFrom]);
  useEffect(() => {
    if (!live) return;
    if (!moveTo || moveTo === moveFrom || (moveTo !== NEW_CASH && !accounts.some((a) => a.id === moveTo))) {
      const cash = accounts.find((a) => a.kind === "CASH" && a.id !== moveFrom);
      setMoveTo(cash?.id ?? (!hasCash ? NEW_CASH : accounts.find((a) => a.id !== moveFrom)?.id ?? ""));
    }
  }, [live, accounts, moveFrom, moveTo, hasCash]);

  // Start on the first card once the family's own accounts load
  useEffect(() => {
    if (live && !accounts.some((a) => a.id === paidFrom)) {
      setPaidFrom((accounts.find((a) => a.kind === "CREDIT_CARD") ?? accounts[0])?.id ?? "");
    }
  }, [live, accounts, paidFrom]);

  // The engine's card check for this amount on this card, a moment after typing stops
  const isCard = accounts.find((a) => a.id === paidFrom)?.kind === "CREDIT_CARD";
  useEffect(() => {
    setCheck(null);
    if (!live || !isCard || !AMOUNT.test(amount.trim())) return;
    const t = setTimeout(() => core.cardCheck(paidFrom, amount.trim()).then(setCheck).catch(() => setCheck(null)), 400);
    return () => clearTimeout(t);
  }, [live, isCard, paidFrom, amount]);

  if (!me) return <Loading />;
  // The family's own parents by name; the kids together, since a kid's own spending is logged by the kid
  const forWhomChoices = ["Whole family", ...members.filter((m) => m.role === "PARENT").map((m) => m.displayName),
    ...(members.some((m) => m.role === "CHILD") ? ["A kid"] : [])];
  const noAccounts = live && accounts.length === 0;

  async function submitMove(e: React.FormEvent) {
    e.preventDefault();
    if (!AMOUNT.test(amount.trim())) {
      setError("Enter the amount as a number, like 500 or 42.50.");
      return;
    }
    setError(null);
    setWarning(null);
    const from = accounts.find((a) => a.id === moveFrom)?.label ?? "";
    const to = targets.find((a) => a.id === moveTo)?.label ?? "";
    const toCard = accounts.find((a) => a.id === moveTo)?.kind === "CREDIT_CARD";
    if (live) {
      try {
        const target = moveTo === NEW_CASH ? (await core.cashBox()).id : moveTo;
        const moved = await core.pay({ amount: amount.trim(), paidFromAccountId: moveFrom, transferToAccountId: target, occurredOn: date || undefined });
        if (moveTo === NEW_CASH) setMoveTo(target);
        setAddedId(moved.id);
        setAdded(`Moved ${moved.amount.text} from ${from} to ${to}. It's your own money moving, so it isn't spending${toCard ? ", and the card's bill is that much smaller" : ""}.`);
        setWarning(moved.warning);
        showSaved(`Saved. Moved ${moved.amount.text} from ${from} to ${to}.`, { href: `/parent/money/add?edit=${moved.id}`, label: "Change it" });
      } catch (err) {
        setError((err as Error).message);
        return;
      }
    } else {
      setAddedId(null);
      setAdded(`Moved ${cur()} ${amount.trim()} from ${from} to ${to}. It isn't spending.`);
      showSaved(`Saved. Moved ${cur()} ${amount.trim()} from ${from} to ${to}.`);
    }
    setAmount("");
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!AMOUNT.test(amount.trim())) {
      setError("Enter the amount as a number, like 186 or 42.50.");
      return;
    }
    setError(null);
    setWarning(null);
    const from = accounts.find((a) => a.id === paidFrom)?.label ?? "";
    const label = labelOf(category, budgets);
    const what = `${label.toLowerCase()}${where ? `, ${where}` : ""}`;
    if (live) {
      try {
        const paid = await core.pay({
          amount: amount.trim(), description: where ? `${label}: ${where}` : label, category,
          paidFromAccountId: paidFrom, occurredOn: date || undefined,
        });
        setAddedId(paid.id);
        // What is left in that budget now, as the core worked it out after this payment
        let left = "";
        try {
          const after = await advice.budgets();
          setBudgets(after);
          const line = after.lines.find((l) => l.category === category);
          left = line ? afterLine(line) : " No monthly budget counts it.";
        } catch {
          /* the message goes without it */
        }
        setAdded(`Added: ${paid.amount.text} for ${what}, paid from ${paid.paidFrom}.${left}${paid.billPaid ? ` ${paid.billPaid}` : ""}`);
        setWarning(paid.warning);
        showSaved(`Saved: ${paid.amount.text} for ${what}.`, { href: `/parent/money/add?edit=${paid.id}`, label: "Change it" });
      } catch (err) {
        setError((err as Error).message);
        return;
      }
    } else {
      setAddedId(null);
      setAdded(`Added: ${cur()} ${amount.trim()} for ${what}, paid from ${from}. It counts toward this month's budget.`);
      showSaved(`Saved: ${cur()} ${amount.trim()} for ${what}.`);
    }
    setAmount("");
    setWhere("");
  }

  return (
    <div className="stack">
      <Back href="/parent/money" label="Money" />
      <Masthead title="Add spending" sub="Anything the family paid for, with or without a receipt" />
      <Link href="/parent/money/pocket" className="link">Giving a child pocket money? Give it here so it reaches their wallet</Link>

      <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
        <Link href="/parent/money#uploads" className="card" style={{ display: "grid", gap: 6, textDecoration: "none", color: "var(--ink)" }}>
          <Icon name="receipt" size={24} />
          <b>Upload a receipt</b>
          <span className="muted">Photo or PDF. I read the lines for you.</span>
        </Link>
        <div className="card strong" style={{ display: "grid", gap: 6, borderWidth: 2 }} aria-current="true">
          <Icon name="plus" size={24} />
          <b>Add a payment</b>
          <span className="muted">No receipt? Type it in.</span>
        </div>
      </div>

      {uaeFeatures() && <Link href="/parent/money/compare" className="link">Buying something big? Compare the shops&apos; prices first</Link>}

      <div className="chips" style={{ marginBottom: 0 }} role="group" aria-label="What to add">
        <button type="button" className={`chip${!moving ? " on" : ""}`} aria-pressed={!moving} onClick={() => { setMoving(false); setAdded(null); setWarning(null); setError(null); }}>
          A payment
        </button>
        <button type="button" className={`chip${moving ? " on" : ""}`} aria-pressed={moving} onClick={() => { setMoving(true); setAdded(null); setWarning(null); setError(null); }}>
          Move money
        </button>
      </div>

      {moving ? (
      <form className="card" onSubmit={submitMove} style={{ gap: 14 }}>
        <p className="muted" style={{ margin: 0 }}>
          Cash out of the bank, a card bill paid, money put in savings. The money stays yours, so it isn&apos;t spending
          and no budget changes. The two balances do.
        </p>
        <label>
          Amount in {cur()}
          <input inputMode="decimal" placeholder="500" value={amount} onChange={(e) => setAmount(e.target.value)} required />
        </label>
        {noAccounts || movable.length === 0 || targets.length < 2 ? (
          <p className="muted" style={{ margin: 0 }}>
            You need two places first, like a bank account and cash. <Link href="/parent/money/accounts" className="link">Add them in Accounts</Link>.
          </p>
        ) : (
          <>
            <AccountPicker label="From" value={moveFrom} onChange={setMoveFrom} accounts={movable} />
            <AccountPicker label="To" value={moveTo} onChange={setMoveTo} accounts={targets.filter((a) => a.id !== moveFrom)} />
          </>
        )}
        <label>
          Date
          <input type="date" value={date} onChange={(e) => setDate(e.target.value)} />
        </label>
        <button type="submit" disabled={noAccounts || targets.length < 2 || !moveFrom || !moveTo}>Move it</button>
        {error && <p className="error" role="alert">{error}</p>}
        {added && <p className="saved-line" role="status">{added}{addedId && <> <Link href={`/parent/money/add?edit=${addedId}`} className="link">Change it</Link></>}</p>}
        {warning && <p className="warn-line" role="alert"><Icon name="warn" size={16} /><span>{warning}</span></p>}
      </form>
      ) : (
      <form className="card" onSubmit={submit} style={{ gap: 14 }}>
        <label>
          Amount in {cur()}
          <input inputMode="decimal" placeholder="186.00" value={amount} onChange={(e) => setAmount(e.target.value)} required />
        </label>
        <BudgetPicker value={category} onChange={setCategory} budgets={budgetsLive ? budgets : null} amount={amount} />
        <label>
          Where
          <input placeholder={category === "CHARITY" ? "Emirates Red Crescent, zakat, sadaqah" : "Family dinner, Dubai Marina"} value={where} onChange={(e) => setWhere(e.target.value)} />
        </label>
        <label>
          Date
          <input type="date" value={date} onChange={(e) => setDate(e.target.value)} />
        </label>
        {noAccounts ? (
          <p className="muted" style={{ margin: 0 }}>
            <b style={{ color: "var(--ink)" }}>Paid from:</b> nothing added yet. <Link href="/parent/money/accounts" className="link">Add your bank account, a card or cash</Link> first,
            so the app knows what paid for it.
          </p>
        ) : (
          <AccountPicker value={paidFrom} onChange={setPaidFrom} accounts={accounts} />
        )}
        {live ? (
          <CardWarning accountId={paidFrom} hint={false} live={check && {
            card: check.card, due: dayLongMonth(check.dueOn), withMinor: check.billWith.minor, freeByDueMinor: check.freeByDue.minor, fits: check.fits,
          }} />
        ) : (
          <CardWarning accountId={paidFrom} hint={false} />
        )}
        {live && check?.fits && <p className="muted">Card check: the bill on {dayLongMonth(check.dueOn)} would be {aed(check.billWith.minor)}, and that is covered.</p>}
        <fieldset style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 4 }}>
          <legend className="muted" style={{ marginBottom: 4 }}>Who was it for?</legend>
          <div className="chips" style={{ marginBottom: 0 }}>
            {forWhomChoices.map((w) => (
              <button key={w} type="button" className={`chip${w === forWhom ? " on" : ""}`} aria-pressed={w === forWhom} onClick={() => setForWhom(w)}>
                {w}
              </button>
            ))}
          </div>
        </fieldset>
        <button type="submit" disabled={noAccounts}>Add it</button>
        {error && <p className="error" role="alert">{error}</p>}
        {added && <p className="saved-line" role="status">{added}{addedId && <> <Link href={`/parent/money/add?edit=${addedId}`} className="link">Change it</Link></>}</p>}
        {warning && <p className="warn-line" role="alert"><Icon name="warn" size={16} /><span>{warning}</span></p>}
      </form>
      )}

      <p className="turn-agent" style={{ fontSize: 14 }}>
        Faster: tell <Link href="/parent/ask">Chat</Link> in your own words, like "taxi to the airport 85 dirhams cash" or "took 500 cash out of ENBD".
      </p>
    </div>
  );
}

const labelOf = (key: string, budgets: BudgetMonth | null) =>
  budgets?.lines.find((l) => l.category === key)?.label ?? PAYMENT_CATEGORIES.find((c) => c.key === key)?.label ?? key;

// "Eating out now has AED 234 left of AED 1,200." The core's figures after the payment, nothing added up here.
function afterLine(l: BudgetLine): string {
  return l.state === "OVER"
    ? ` ${l.label} is now ${l.over.text} over its ${l.limit.text} budget.`
    : ` ${l.label} now has ${l.left.text} left of ${l.limit.text} this month.`;
}

// Which budget the payment comes out of: the family's own budgets first, each with what is left this month, then the
// kinds of spending that no monthly budget covers. Under it, one line on the chosen budget before this payment.
function BudgetPicker({ value, onChange, budgets, amount }: {
  value: string; onChange: (key: string) => void; budgets: BudgetMonth | null; amount: string;
}) {
  // Only budgets a typed payment can go into (the core's payment kinds); a kids' pocket-money budget is not one
  const lines = (budgets?.lines ?? []).filter((l) => PAYMENT_CATEGORIES.some((c) => c.key === l.category));
  const others = PAYMENT_CATEGORIES.filter((c) => !lines.some((l) => l.category === c.key));
  const chosen = lines.find((l) => l.category === value);
  // Typed amount against what is left, both in fils: a comparison only, to warn before saving
  const typed = AMOUNT.test(amount.trim()) ? Math.round(Number(amount.trim()) * 100) : null;
  const goesOver = chosen && chosen.state !== "OVER" && typed != null && typed > chosen.left.minor;
  return (
    <fieldset style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 6 }}>
      <legend className="muted" style={{ marginBottom: 4 }}>Which budget does it come out of?</legend>
      {lines.length > 0 && (
        <div className="chips" style={{ marginBottom: 0 }}>
          {lines.map((l) => (
            <button key={l.category} type="button" className={`chip budget-pick${l.category === value ? " on" : ""}${l.state === "OVER" ? " over" : ""}`}
              aria-pressed={l.category === value} onClick={() => onChange(l.category)}>
              <span>{l.label}</span>
              <small>{l.state === "OVER" ? `${l.over.text} over` : `${l.left.text} left`}</small>
            </button>
          ))}
        </div>
      )}
      {lines.length > 0 && <span className="muted" style={{ fontSize: 13 }}>Not in a monthly budget</span>}
      <div className="chips" style={{ marginBottom: 0 }}>
        {others.map((c) => (
          <button key={c.key} type="button" className={`chip${c.key === value ? " on" : ""}`} aria-pressed={c.key === value} onClick={() => onChange(c.key)}>
            {c.label}
          </button>
        ))}
      </div>
      <p className={goesOver || chosen?.state === "OVER" ? "warn-line" : "muted"} role="status" style={{ margin: 0, fontSize: 14 }}>
        {chosen
          ? chosen.state === "OVER"
            ? `${chosen.label} is already ${chosen.over.text} over its ${chosen.limit.text} budget this month.`
            : goesOver
              ? `Comes out of ${chosen.label}, which has ${chosen.left.text} left. This payment takes it over budget.`
              : `Comes out of ${chosen.label}: ${chosen.left.text} left of ${chosen.limit.text} this month.`
          : budgets
            ? "No monthly budget counts this. It still shows in Spending and the statement."
            : "Pick what it was for."}
      </p>
    </fieldset>
  );
}
