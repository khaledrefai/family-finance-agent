"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { cur } from "@/lib/api";
import { core, PocketKid, useAccounts } from "@/lib/live";
import { AccountPicker, Back, Icon, Loading, Masthead } from "../../../ui";
import { showSaved } from "@/lib/saved";
import { useSession } from "../../../use-session";

// Give pocket money: the parent picks the child, the amount (their weekly amount from the plan to start with) and
// what it was paid from. The core saves one payment out of that account (category POCKET_MONEY) and puts the same
// amount in the child's wallet, so the child sees it at once. The child's own spending of it later is theirs and no
// family budget counts it again. Undo (Change it, then Take this payment back) takes back both.
const AMOUNT = /^\d+(\.\d{1,2})?$/;

export default function PocketMoneyPage() {
  const { me } = useSession("PARENT");
  const { accounts, live } = useAccounts(!!me);
  const [kids, setKids] = useState<PocketKid[] | null>(null);
  const [kid, setKid] = useState("");
  const [amount, setAmount] = useState("");
  const [paidFrom, setPaidFrom] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<{ text: string; id: string } | null>(null);
  const [warning, setWarning] = useState<string | null>(null);

  useEffect(() => {
    if (!me) return;
    // Family > a child's "Give pocket money" opens this with ?kid=<member id>
    const wanted = new URLSearchParams(window.location.search).get("kid");
    core.pocketKids().then((k) => {
      setKids(k);
      const first = k.find((x) => x.memberId === wanted) ?? k[0];
      if (first) {
        setKid(first.memberId);
        if (first.weekly) setAmount(plainAmount(first.weekly.minor));
      }
    }).catch(() => setKids([]));
  }, [me]);

  // Pocket money is usually handed over in cash, so start on cash at home, then the parent's own bank account
  useEffect(() => {
    if (!live || accounts.some((a) => a.id === paidFrom)) return;
    const cash = accounts.find((a) => a.kind === "CASH");
    const bank = accounts.find((a) => a.kind === "BANK" && a.owner === me?.displayName) ?? accounts.find((a) => a.kind === "BANK");
    setPaidFrom((cash ?? bank ?? accounts[0])?.id ?? "");
  }, [live, accounts, paidFrom, me]);

  if (!me || kids === null) return <Loading />;
  const chosen = kids.find((k) => k.memberId === kid);

  function pick(k: PocketKid) {
    setKid(k.memberId);
    if (k.weekly) setAmount(plainAmount(k.weekly.minor));
    setDone(null);
    setWarning(null);
  }

  async function give(e: React.FormEvent) {
    e.preventDefault();
    if (!chosen) return;
    if (!AMOUNT.test(amount.trim())) {
      setError("Enter the amount as a number, like 50 or 12.50.");
      return;
    }
    setError(null);
    setWarning(null);
    setBusy(true);
    try {
      const paid = await core.pay({ amount: amount.trim(), category: "POCKET_MONEY", forMemberId: chosen.memberId, paidFromAccountId: paidFrom });
      const after = await core.pocketKids().catch(() => null);
      if (after) setKids(after);
      const wallet = after?.find((k) => k.memberId === chosen.memberId)?.balance.text;
      setDone({
        id: paid.id,
        text: `Gave ${chosen.name} ${paid.amount.text} from ${paid.paidFrom}. It's in ${chosen.name}'s wallet now${wallet ? ` (${wallet})` : ""}, and ${chosen.name} can see it in the app.`,
      });
      setWarning(paid.warning);
      showSaved(`Saved. ${chosen.name} got ${paid.amount.text} in their wallet.`);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="stack">
      <Back href="/parent/family" label="Family" />
      <Masthead title="Give pocket money" sub="It leaves your account and lands in your child's wallet" />

      {kids.length === 0 ? (
        <div className="card">
          <p style={{ margin: 0 }}>There are no kids in the family yet. <Link href="/parent/family" className="link">Add a child in Family</Link> first.</p>
        </div>
      ) : (
        <form className="card" onSubmit={give} style={{ gap: 14 }}>
          <fieldset style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 6 }}>
            <legend className="muted" style={{ marginBottom: 4 }}>Who is it for?</legend>
            <div className="chips" style={{ marginBottom: 0 }}>
              {kids.map((k) => (
                <button key={k.memberId} type="button" className={`chip budget-pick${k.memberId === kid ? " on" : ""}`} aria-pressed={k.memberId === kid} onClick={() => pick(k)}>
                  <span>{k.name}</span>
                  <small>{k.balance.text} in wallet</small>
                </button>
              ))}
            </div>
          </fieldset>
          <label>
            Amount in {cur()}
            <input inputMode="decimal" placeholder="50" value={amount} onChange={(e) => setAmount(e.target.value)} required />
          </label>
          {chosen && (
            <p className="muted" style={{ margin: 0, fontSize: 14 }}>
              {chosen.weekly
                ? `${chosen.name}'s plan says ${chosen.weekly.text} a week.`
                : `${chosen.name} has no weekly amount in the plan yet.`}{" "}
              <Link href="/parent/money/budgets" className="link">Change it in Budgets and pocket money</Link>
            </p>
          )}
          {live && accounts.length === 0 ? (
            <p className="muted" style={{ margin: 0 }}>
              <b style={{ color: "var(--ink)" }}>Paid from:</b> nothing added yet. <Link href="/parent/money/accounts" className="link">Add cash or a bank account</Link> first.
            </p>
          ) : (
            <AccountPicker value={paidFrom} onChange={setPaidFrom} accounts={accounts} />
          )}
          <button type="submit" disabled={busy || !chosen || !paidFrom}>{busy ? "Giving…" : `Give ${chosen?.name ?? ""} the money`}</button>
          {error && <p className="error" role="alert">{error}</p>}
          {done && (
            <p className="muted" role="status">
              {done.text} <Link href={`/parent/money/add?edit=${done.id}`} className="link">Change or undo it</Link>
            </p>
          )}
          {warning && <p className="warn-line" role="alert"><Icon name="warn" size={16} /><span>{warning}</span></p>}
        </form>
      )}

      <p className="muted" style={{ fontSize: 14 }}>
        It counts once: when it leaves your account. What {chosen?.name ?? "your child"} buys with it later is their own spending, so no family budget counts it again.
      </p>
      <p className="turn-agent" style={{ fontSize: 14 }}>
        Faster: tell <Link href="/parent/ask">Chat</Link>, like &quot;gave {chosen?.name ?? "Layla"} 50 pocket money cash&quot;.
      </p>
    </div>
  );
}

// 5000 fils -> "50", 1250 -> "12.50": the plan's own amount, only written out for the input
function plainAmount(minor: number): string {
  return minor % 100 === 0 ? String(minor / 100) : (minor / 100).toFixed(2);
}
