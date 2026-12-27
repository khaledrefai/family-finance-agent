"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { cur } from "@/lib/api";
import { core, EditablePayment, PAYMENT_CATEGORIES, useAccounts } from "@/lib/live";
import { AccountPicker, Back, Icon, Loading, Masthead } from "../../../ui";
import { useSession } from "../../../use-session";
import { savedNote, showSaved } from "@/lib/saved";

// Change a saved payment (Add spending ?edit=<id>): its budget, amount, date, shop and what paid it, or a move's
// amount, date and boxes. The core (PATCH /api/payments/{id}) saves it, and budgets, box balances and card bills
// follow because they are worked out from the payments. One read from a statement or receipt keeps the document's
// amount, date and box, so only its budget and shop change. A typed-in one can also be taken back.
const AMOUNT = /^\d+(\.\d{1,2})?$/;

export function EditPayment({ id }: { id: string }) {
  const { me } = useSession("PARENT");
  const { accounts, live } = useAccounts(!!me);
  const [p, setP] = useState<EditablePayment | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [amount, setAmount] = useState("");
  const [category, setCategory] = useState("");
  const [where, setWhere] = useState("");
  const [date, setDate] = useState("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const [warning, setWarning] = useState<string | null>(null);
  const [gone, setGone] = useState(false);

  useEffect(() => {
    if (!me) return;
    core.payment(id).then((x) => {
      setP(x);
      setAmount(x.amount.text.replace(/[^\d.]/g, ""));
      setCategory(x.category);
      // Add spending saves "Restaurant: Dubai Marina"; the chosen budget shows as a chip, so only the place is typed here
      setWhere(x.merchant ?? x.description.replace(/^(Restaurant|Hotel|Transport|Groceries|Shopping|Paying off a debt|Other): /, ""));
      setDate(x.occurredOn);
      setFrom(x.paidFromAccountId ?? "");
      setTo(x.transferToAccountId ?? "");
    }).catch((e) => setFailed((e as Error).message));
  }, [me, id]);

  if (!me) return <Loading />;
  const back = <Back href="/parent/money" label="Money" />;
  if (failed) {
    return (
      <div className="stack">
        {back}
        <Masthead title="Change a payment" />
        <p className="error" role="alert">{failed}</p>
      </div>
    );
  }
  if (!p || !live) return <Loading />;
  if (gone) {
    return (
      <div className="stack">
        {back}
        <Masthead title="Payment taken back" />
        <p className="muted" role="status">It no longer counts in any budget, and the money is back in its box.</p>
        <Link href="/parent/money/add" className="link">Add it again the right way</Link>
      </div>
    );
  }

  const full = p.fullEdit;
  const movable = accounts.filter((a) => a.kind !== "CREDIT_CARD");

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (!p) return;
    if (full && !AMOUNT.test(amount.trim())) {
      setError("Enter the amount as a number, like 186 or 42.50.");
      return;
    }
    setError(null);
    setWarning(null);
    setSaved(null);
    setBusy(true);
    try {
      const label = PAYMENT_CATEGORIES.find((c) => c.key === category)?.label ?? category;
      const body = p.move
        ? { amount: amount.trim(), occurredOn: date, paidFromAccountId: from, transferToAccountId: to }
        : full
          ? { amount: amount.trim(), occurredOn: date, paidFromAccountId: from, category, merchant: where.trim(), description: where.trim() || label }
          : { category, merchant: where.trim() };
      const r = await core.changePayment(p.id, body);
      const budget = p.move ? "" : r.category === "POCKET_MONEY" ? " The child's wallet has the same amount." : ` It now counts in ${PAYMENT_CATEGORIES.find((c) => c.key === r.category)?.label ?? r.category}${r.category === "DEBT" || r.category === "OTHER" || r.category === "CHARITY" ? ", which has no monthly budget" : ""}.`;
      setSaved(savedNote(`Saved: ${r.amount.text}, paid from ${r.paidFrom}.${budget} Budgets and balances are updated.${r.billPaid ? ` ${r.billPaid}` : ""}`));
      setWarning(r.warning);
      setP({ ...p, category: r.category, amount: r.amount, occurredOn: date, paidFromAccountId: from, transferToAccountId: to || null });
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function takeBack() {
    if (!p) return;
    setBusy(true);
    setError(null);
    try {
      await core.undoPayment(p.id);
      setGone(true);
      showSaved("Done. The payment is taken back.");
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="stack">
      {back}
      <Masthead title={p.move ? "Change a move" : "Change a payment"} sub={`${p.source} · ${p.description}`} />

      <form className="card" onSubmit={save} style={{ gap: 14 }}>
        {!full && (
          <p className="muted" style={{ margin: 0 }}>
            This came from a statement or receipt, so its amount, date and card stay as the document says. You can change its budget and the shop.
          </p>
        )}
        <label>
          Amount in {cur()}
          <input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} disabled={!full} required />
        </label>

        {p.category === "POCKET_MONEY" && (
          <p className="muted" style={{ margin: 0 }}>
            Pocket money in a child&apos;s wallet. A new amount changes the wallet too; taking it back takes it out of the wallet.
          </p>
        )}
        {!p.move && p.category !== "POCKET_MONEY" && (
          <fieldset style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 4 }}>
            <legend className="muted" style={{ marginBottom: 4 }}>Which budget is it?</legend>
            <div className="chips" style={{ marginBottom: 0 }}>
              {PAYMENT_CATEGORIES.map((c) => (
                <button key={c.key} type="button" className={`chip${c.key === category ? " on" : ""}`} aria-pressed={c.key === category} onClick={() => setCategory(c.key)}>
                  {c.label}
                </button>
              ))}
            </div>
            {category === "DEBT" && (
              <span className="muted" style={{ fontSize: 14 }}>
                Paying back money you owed. It comes out of the box that paid it, but no monthly budget counts it.
              </span>
            )}
          </fieldset>
        )}

        {!p.move && (
          <label>
            Where or what
            <input value={where} onChange={(e) => setWhere(e.target.value)} placeholder="Family dinner, Dubai Marina" />
          </label>
        )}

        <label>
          Date
          <input type="date" value={date} onChange={(e) => setDate(e.target.value)} disabled={!full} required />
        </label>

        {p.move ? (
          <>
            <AccountPicker label="From" value={from} onChange={setFrom} accounts={movable} />
            <AccountPicker label="To" value={to} onChange={setTo} accounts={accounts.filter((a) => a.id !== from)} />
          </>
        ) : full ? (
          <AccountPicker value={from} onChange={setFrom} accounts={accounts} />
        ) : null}

        {p.billPaid && !saved && <p className="muted" style={{ margin: 0 }}>{p.billPaid} If you change the amount or the words, it is checked again.</p>}

        <button type="submit" disabled={busy}>{busy ? "Saving…" : "Save the change"}</button>
        {error && <p className="error" role="alert">{error}</p>}
        {saved && <p className="saved-line" role="status">{saved}</p>}
        {warning && <p className="warn-line" role="alert"><Icon name="warn" size={16} /><span>{warning}</span></p>}
      </form>

      {p.canDelete && (
        <button type="button" className="quiet" style={{ justifySelf: "start" }} disabled={busy} onClick={takeBack}>
          Take this {p.move ? "move" : "payment"} back
        </button>
      )}
    </div>
  );
}
