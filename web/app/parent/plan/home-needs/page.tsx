"use client";

import { useEffect, useState } from "react";
import { uaeFeatures } from "@/lib/api";
import { dayLongMonth, useAccounts } from "@/lib/live";
import type { Comparison, Offer } from "@/lib/prices";
import { DemoOrder, Fit, HomeNeed, homeNeeds, HomeNeedsBoard, orders } from "@/lib/shopping";
import { DemoOrderCard } from "../../../demo-order";
import { savedNote } from "@/lib/saved";
import { PriceResults, PriceSearching } from "../../../price-results";
import { AccountPicker, Back, Loading, Masthead, TRUST } from "../../../ui";
import { useSession } from "../../../use-session";

// Home needs put off because a month's money didn't stretch (a vacuum cleaner, bed sheets). The core says which fit
// now, in the parents' order, inside what is free until pay day. "Find the best price" searches the shops; the
// parent taps "Buy it for me" on an offer and confirms: the app places a demo order (no real shop order, no real
// money) and records the payment under Home, with Cancel. "Bought it myself" records what was paid elsewhere.
const FIT: Record<Fit, { label: string; cls: string }> = {
  FITS: { label: "Fits now", cls: "fits" },
  TIGHT: { label: "Fits, just", cls: "tight" },
  WAIT: { label: "Waits", cls: "wait" },
  NO_PRICE: { label: "No price yet", cls: "wait" },
};

function lastMonth() {
  const d = new Date();
  d.setDate(1);
  d.setMonth(d.getMonth() - 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}`;
}

export default function HomeNeedsPage() {
  const { me } = useSession("PARENT");
  const { accounts, live } = useAccounts(!!me);
  const [board, setBoard] = useState<HomeNeedsBoard | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [paidFrom, setPaidFrom] = useState("");
  // The need being priced, and its comparison
  const [open, setOpen] = useState<string | null>(null);
  const [searching, setSearching] = useState<string | null>(null);
  const [comparison, setComparison] = useState<Comparison | null>(null);
  const [typed, setTyped] = useState({ amount: "", store: "" });
  const [form, setForm] = useState({ name: "", estimate: "", earlier: true });
  const [undo, setUndo] = useState<{ id: string; name: string } | null>(null);
  const [confirm, setConfirm] = useState<{ need: HomeNeed; offer: Offer } | null>(null);
  const [order, setOrder] = useState<DemoOrder | null>(null);
  const [typing, setTyping] = useState(false);
  const uae = uaeFeatures();

  useEffect(() => {
    if (!me) return;
    homeNeeds.board().then(setBoard).catch((e) => setError((e as Error).message));
  }, [me]);

  useEffect(() => {
    if (live && !accounts.some((a) => a.id === paidFrom)) {
      setPaidFrom((accounts.find((a) => a.kind === "CREDIT_CARD") ?? accounts[0])?.id ?? "");
    }
  }, [live, accounts, paidFrom]);

  if (!me || (!board && !error)) return <Loading />;

  async function run<T>(work: () => Promise<T>, after: (t: T) => void) {
    if (busy) return;
    setBusy(true);
    try {
      after(await work());
      setError(null);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  function add(e: React.FormEvent) {
    e.preventDefault();
    if (!form.name.trim()) return;
    run(() => homeNeeds.add({ name: form.name, estimate: form.estimate || undefined, plannedFor: form.earlier ? lastMonth() : undefined }),
      (b) => { setBoard(b); setForm({ name: "", estimate: "", earlier: true }); setNote(savedNote(`Added ${form.name.trim()} to the list.`)); });
  }

  async function findPrice(n: HomeNeed) {
    if (searching) return;
    setOpen(n.id);
    setComparison(null);
    setConfirm(null);
    setTyping(false);
    setSearching(n.name);
    setNote(null);
    try {
      const r = await homeNeeds.prices(n.id, paidFrom || undefined);
      setComparison(r.comparison);
      setBoard(r.board);
      setError(null);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSearching(null);
    }
  }

  function placeOrder() {
    if (!comparison || !confirm) return;
    const { need, offer } = confirm;
    run(() => orders.homeNeed({ needId: need.id, comparisonId: comparison.id, offerKey: offer.key, paidFromAccountId: paidFrom }), (r) => {
      setBoard(r.board);
      setOrder(r.order);
      setOpen(null);
      setComparison(null);
      setConfirm(null);
      setUndo(null);
      setNote(savedNote(`Demo order ${r.order.ref} placed: ${need.name}, ${r.order.total.text} at ${r.order.store}.`));
    });
  }

  function cancelOrder() {
    if (!order) return;
    run(async () => {
      const cancelled = await orders.cancel(order.id);
      return { cancelled, board: await homeNeeds.board() };
    }, ({ cancelled, board: nb }) => {
      setOrder(cancelled);
      setBoard(nb);
      setNote(savedNote(`Cancelled ${cancelled.ref}: the payment is gone and it is back on the list.`));
    });
  }

  function boughtTyped(n: HomeNeed) {
    if (!typed.amount.trim()) return;
    run(() => homeNeeds.bought(n.id, { amount: typed.amount, store: typed.store || undefined, paidFromAccountId: paidFrom }), (r) => done(n, r));
  }

  function done(n: HomeNeed, r: Awaited<ReturnType<typeof homeNeeds.bought>>) {
    setBoard(r.board);
    setOpen(null);
    setComparison(null);
    setTyped({ amount: "", store: "" });
    setUndo({ id: n.id, name: n.name });
    setNote(savedNote(`Recorded: ${r.payment.amount.text}${r.payment.merchant ? ` at ${r.payment.merchant}` : ""} for ${n.name}, paid from ${r.payment.paidFrom}. It counts under Home this month.`)
      + (r.payment.warning ? ` ${r.payment.warning}` : ""));
  }

  const b = board;
  return (
    <div className="stack">
      <Back href="/parent/plan" label="Plan" />
      <Masthead title="Home needs" sub="Things for the home you put off, and when they fit" />

      {b && (
        <section className="card" style={{ display: "grid", gap: 6 }} aria-live="polite">
          <div className="row" style={{ padding: 0 }}>
            <span className="card-title">Free until pay day</span>
            <b className="offer-total">{b.free.text}</b>
          </div>
          {b.facts.slice(1).map((f) => <span key={f} className="muted">{f}</span>)}
          {b.nextPayOn && <span className="muted" style={{ fontSize: 13 }}>Next pay day {dayLongMonth(b.nextPayOn)}, after the bills and budgets.</span>}
        </section>
      )}

      {note && <div className="sent-note" role="status">{note}{undo && (
        <> <button type="button" className="text" disabled={busy} onClick={() => run(() => homeNeeds.undoBought(undo.id), (nb) => {
          setBoard(nb); setNote(savedNote(`Undone: ${undo.name} is back on the list and the payment is gone.`)); setUndo(null);
        })}>Undo</button></>
      )}</div>}
      {error && <p className="error" role="alert">{error}</p>}
      {order && <DemoOrderCard order={order} onCancel={cancelOrder} busy={busy} />}

      {b && b.waiting.length === 0 && (
        <p className="empty">Nothing waiting. When you put off something for the home, add it here and the app says when it fits.</p>
      )}

      {b && b.waiting.map((n, i) => (
        <section key={n.id} className="card" style={{ display: "grid", gap: 8 }}>
          <div className="row" style={{ padding: 0, alignItems: "flex-start" }}>
            <span style={{ display: "grid", gap: 2 }}>
              <b>{n.name}</b>
              <span className="muted" style={{ fontSize: 13 }}>
                {n.best ? `Best price ${n.best.text} at ${n.bestStore}` : n.estimate ? `About ${n.estimate.text} (your guess)` : "No price yet"}
                {n.waitingSince ? ` · waiting since ${n.waitingSince}` : ""}
              </span>
            </span>
            {n.fit && <span className={`stamp-mini ${FIT[n.fit].cls}`}>{FIT[n.fit].label}</span>}
          </div>
          {n.freeAfter && <span className="muted" style={{ fontSize: 13 }}>{n.freeAfter.text} stays free after this{i > 0 ? " and the ones above it that fit" : ""}.</span>}
          <div className="chips" style={{ marginBottom: 0 }}>
            {uae && <button type="button" className="chip" disabled={!!searching || busy} onClick={() => findPrice(n)}>
              {n.best ? "Check the price again" : "Find the best price"}
            </button>}
            <button type="button" className="chip" disabled={busy} onClick={() => { setOpen(n.id); setComparison(null); setConfirm(null); setTyping(true); }}>
              Bought it myself
            </button>
            {i > 0 && <button type="button" className="chip" disabled={busy} onClick={() => run(() => homeNeeds.change(n.id, { up: true }), setBoard)}>Move up</button>}
            <button type="button" className="chip" disabled={busy} onClick={() => run(() => homeNeeds.remove(n.id), (nb) => { setBoard(nb); setNote(savedNote(`Removed ${n.name}.`)); setUndo(null); })}>
              Remove
            </button>
          </div>

          {open === n.id && (
            <div className="stack" style={{ gap: 10 }}>
              <AccountPicker label="Paying with" value={paidFrom} onChange={setPaidFrom} accounts={accounts} />
              {searching === n.name && <PriceSearching what={n.name} />}
              {!searching && comparison && (
                <>
                  <p className="muted" style={{ margin: 0 }}>Tap Buy it for me on the offer you want. The app places a demo order for you.</p>
                  <PriceResults comparison={comparison} action="Buy it for me" onPick={(o) => setConfirm({ need: n, offer: o })} busy={busy} showLinks />
                  {confirm && confirm.need.id === n.id && (
                    <div className="card confirm" role="dialog" aria-label="Place a demo order" style={{ display: "grid", gap: 8 }}>
                      <b>Place a demo order?</b>
                      <span>{confirm.offer.title} at {confirm.offer.store}: {confirm.offer.total.text}, paid from {accounts.find((a) => a.id === paidFrom)?.label ?? "the account picked above"}.</span>
                      <span className="muted" style={{ fontSize: 13 }}>Demo only: no real order goes to the shop and no money moves. The payment is recorded under Home so your budgets show it, and you can cancel it.</span>
                      <div className="row" style={{ padding: 0, gap: 8, justifyContent: "flex-start" }}>
                        <button type="button" disabled={busy || !paidFrom} onClick={placeOrder}>{busy ? "Placing…" : "Place the demo order"}</button>
                        <button type="button" className="quiet" disabled={busy} onClick={() => setConfirm(null)}>Not now</button>
                      </div>
                    </div>
                  )}
                </>
              )}
              {!searching && !comparison && !typing && uae && (
                <button type="button" style={{ justifySelf: "start" }} onClick={() => findPrice(n)}>Find the best price to buy it</button>
              )}
              {!searching && (typing || comparison) && (
                <form className="stack" style={{ gap: 8 }} onSubmit={(e) => { e.preventDefault(); boughtTyped(n); }}>
                  <span className="muted" style={{ fontSize: 13 }}>{comparison ? "Bought it yourself somewhere else? " : ""}Say what you paid:</span>
                  <div className="row" style={{ padding: 0, gap: 8 }}>
                    <input inputMode="decimal" placeholder="Amount" aria-label="Amount paid" value={typed.amount}
                      onChange={(e) => setTyped({ ...typed, amount: e.target.value })} style={{ flex: 1 }} />
                    <input placeholder="Shop (optional)" aria-label="Shop" value={typed.store}
                      onChange={(e) => setTyped({ ...typed, store: e.target.value })} style={{ flex: 1 }} />
                  </div>
                  <button type="submit" disabled={busy || !typed.amount.trim() || !paidFrom}>Record the payment</button>
                </form>
              )}
            </div>
          )}
        </section>
      ))}

      <form className="card" style={{ gap: 10 }} onSubmit={add}>
        <span className="card-title">Add a home need</span>
        <label>
          What is it?
          <input placeholder="A vacuum cleaner, curtains, a new mattress" value={form.name} maxLength={120}
            onChange={(e) => setForm({ ...form, name: e.target.value })} />
        </label>
        <label>
          About how much? (optional)
          <input inputMode="decimal" placeholder="450" value={form.estimate} onChange={(e) => setForm({ ...form, estimate: e.target.value })} />
        </label>
        <label className="option" style={{ alignItems: "center" }}>
          <input type="checkbox" checked={form.earlier} onChange={(e) => setForm({ ...form, earlier: e.target.checked })} />
          <span>It was planned last month and put off</span>
        </label>
        <button type="submit" disabled={busy || !form.name.trim()}>Add to the list</button>
      </form>

      {b && b.bought.length > 0 && (
        <section className="card" style={{ display: "grid", gap: 4 }}>
          <span className="card-title">Bought lately</span>
          <div className="rows">
            {b.bought.map((n) => (
              <div key={n.id} className="row">
                <span>{n.name}{n.boughtOn ? <span className="muted"> · {dayLongMonth(n.boughtOn)}</span> : null}</span>
                <span className="muted">Under Home</span>
              </div>
            ))}
          </div>
        </section>
      )}

      {!uae && <p className="muted" style={{ fontSize: 14 }}>Price search looks in UAE shops only, so type what you paid when you buy one.</p>}
      <p className="trust" style={{ textAlign: "center" }}>{TRUST}</p>
    </div>
  );
}
