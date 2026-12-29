"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { core, useAccounts } from "@/lib/live";
import { sourceLine } from "@/lib/prices";
import { DemoOrder, groceries, GroceryPrices, orders } from "@/lib/shopping";
import { DemoOrderCard } from "../../../demo-order";
import { savedNote } from "@/lib/saved";
import { PriceSearching } from "../../../price-results";
import { AccountPicker, Back, Loading, Masthead, TRUST, UaeOnlyNote } from "../../../ui";
import { useSession, useUaeFeatures } from "../../../use-session";

// This week's groceries: the saved dinners' shopping list (plus anything typed in) priced in UAE shops, one search
// per line. The core picks the cheapest shop for each line and says what the list costs in one place. "Buy it for me"
// places a demo order (no real shop order, no real money) at the cheapest shops or at one shop, and records the
// payment under Groceries, with Cancel. "Bought them yourself?" records what was paid elsewhere, with Undo.
export default function GroceriesPage() {
  const uae = useUaeFeatures();
  if (!uae) return <div className="stack"><Back href="/parent/plan" label="Plan" /><UaeOnlyNote what="Grocery prices" why="They come from UAE shops, in dirhams." /></div>;
  return <GroceriesLive />;
}

function GroceriesLive() {
  const { me } = useSession("PARENT");
  const { accounts, live } = useAccounts(!!me);
  const [extras, setExtras] = useState<string[]>([]);
  const [extra, setExtra] = useState("");
  const [prices, setPrices] = useState<GroceryPrices | null>(null);
  const [finding, setFinding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [paidFrom, setPaidFrom] = useState("");
  const [paid, setPaid] = useState({ amount: "", store: "" });
  const [busy, setBusy] = useState(false);
  const [recorded, setRecorded] = useState<{ id: string; text: string } | null>(null);
  const [where, setWhere] = useState(""); // "" = the cheapest shop for each
  const [confirming, setConfirming] = useState(false);
  const [order, setOrder] = useState<DemoOrder | null>(null);

  useEffect(() => {
    if (live && !accounts.some((a) => a.id === paidFrom)) {
      setPaidFrom((accounts.find((a) => a.kind === "CREDIT_CARD") ?? accounts[0])?.id ?? "");
    }
  }, [live, accounts, paidFrom]);

  if (!me) return <Loading />;

  async function find(list = extras) {
    if (finding) return;
    setFinding(true);
    setRecorded(null);
    setConfirming(false);
    setWhere("");
    try {
      const p = await groceries.prices(list);
      setPrices(p);
      const one = p.shops[0];
      setPaid({ amount: (p.total.minor / 100).toFixed(2), store: one && one.missing === 0 ? one.store : "" });
      setError(null);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setFinding(false);
    }
  }

  function addExtra(e: React.FormEvent) {
    e.preventDefault();
    const t = extra.trim();
    if (!t || extras.length >= 10 || extras.some((x) => x.toLowerCase() === t.toLowerCase())) return;
    setExtras([...extras, t]);
    setExtra("");
  }

  async function bought(e: React.FormEvent) {
    e.preventDefault();
    if (busy || !paid.amount.trim() || !paidFrom) return;
    setBusy(true);
    try {
      const p = await core.pay({
        amount: paid.amount, description: prices?.weekLabel ? `Groceries for ${prices.weekLabel}` : "Groceries this week",
        merchant: paid.store || undefined, category: "GROCERIES", paidFromAccountId: paidFrom,
      });
      setRecorded({ id: p.id, text: savedNote(`Recorded: ${p.amount.text}${paid.store ? ` at ${paid.store}` : ""}, paid from ${p.paidFrom}. It counts toward this month's groceries.`)
        + (p.warning ? ` ${p.warning}` : "") });
      setError(null);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function placeOrder() {
    if (busy || !paidFrom) return;
    setBusy(true);
    try {
      const o = await orders.groceries({ extras, store: where || undefined, paidFromAccountId: paidFrom });
      setOrder(o);
      setConfirming(false);
      savedNote(`Demo order ${o.ref} placed: ${o.total.text} at ${o.store}.`);
      setError(null);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function cancelOrder() {
    if (!order || busy) return;
    setBusy(true);
    try {
      const o = await orders.cancel(order.id);
      setOrder(o);
      savedNote(`Cancelled ${o.ref}: the groceries payment is gone.`);
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function undo() {
    if (!recorded || busy) return;
    setBusy(true);
    try {
      await core.undoPayment(recorded.id);
      setRecorded(null);
      savedNote("Undone: the groceries payment is gone.");
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  const p = prices;
  return (
    <div className="stack">
      <Back href="/parent/plan/meals" label="Weekly dinners" />
      <Masthead title="This week's groceries" sub="The best price for each thing on the list, then one payment" />

      <section className="card" style={{ gap: 10, display: "grid" }}>
        <span className="muted">The list comes from this week&apos;s saved dinners. <Link href="/parent/plan/meals" className="link">Plan the week</Link> first if there is none.</span>
        <form className="row" style={{ padding: 0, gap: 8 }} onSubmit={addExtra}>
          <input placeholder="Anything else? Washing powder, nappies" aria-label="Something else to buy" value={extra} maxLength={80}
            onChange={(e) => setExtra(e.target.value)} style={{ flex: 1 }} />
          <button type="submit" className="quiet" disabled={!extra.trim() || extras.length >= 10}>Add</button>
        </form>
        {extras.length > 0 && (
          <div className="chips" style={{ marginBottom: 0 }}>
            {extras.map((x) => (
              <button key={x} type="button" className="chip" aria-label={`Remove ${x}`} onClick={() => setExtras(extras.filter((y) => y !== x))}>{x} ×</button>
            ))}
          </div>
        )}
        <button type="button" disabled={finding} onClick={() => find()}>{p ? "Check the prices again" : "Find the best prices"}</button>
      </section>

      {finding && <PriceSearching what="this week's groceries" />}
      {error && <p className="error" role="alert">{error}</p>}

      {!finding && p && (
        <>
          <section className="card" style={{ display: "grid", gap: 6 }}>
            <div className="row" style={{ padding: 0 }}>
              <span className="card-title">Cheapest shop for each</span>
              <b className="offer-total">{p.total.text}</b>
            </div>
            {p.facts.slice(1).map((f) => <span key={f} className="muted">{f}</span>)}
            <span className="muted" style={{ fontSize: 13 }}>{sourceLine(p)} · {p.found} of {p.lines.length} found</span>
          </section>

          {p.shops.length > 0 && (
            <section className="card" style={{ display: "grid", gap: 4 }}>
              <span className="card-title">All in one place</span>
              <div className="rows">
                {p.shops.map((s) => (
                  <div key={s.store} className="row">
                    <span>{s.store} <span className="muted">· {s.lines} of {p.lines.length}{s.missing ? `, not the other ${s.missing}` : ""}</span></span>
                    <b>{s.total.text}</b>
                  </div>
                ))}
              </div>
            </section>
          )}

          <section className="card" style={{ display: "grid", gap: 4 }}>
            <span className="card-title">The list</span>
            <div className="rows">
              {p.lines.map((l) => (
                <div key={l.key} className="row shop-line">
                  <span style={{ display: "grid", gap: 2 }}>
                    <span>{l.packs > 1 ? `${l.packs} × ` : ""}{l.name}{l.pack ? <span className="muted"> · {l.pack}</span> : null}</span>
                    <span className="muted" style={{ fontSize: 13 }}>
                      {l.store
                        ? <>{l.link ? <a href={l.link} target="_blank" rel="noopener noreferrer" className="link">{l.store}</a> : l.store}: {l.title}</>
                        : l.savedCost ? "Not found in the shops: our saved price" : "Not found in the shops"}
                    </span>
                  </span>
                  <b>{l.cost ? l.cost.text : "?"}</b>
                </div>
              ))}
            </div>
            <span className="muted" style={{ fontSize: 13 }}>Check the pack size on the shop&apos;s page before you pay. Delivery isn&apos;t included.</span>
          </section>

          {order && <DemoOrderCard order={order} onCancel={cancelOrder} busy={busy} />}

          {p.found > 0 && (!order || order.status === "CANCELLED") && (
            <section className="card" style={{ display: "grid", gap: 10 }}>
              <span className="card-title">Buy it for me</span>
              <span className="muted">The app places a demo order for what the shops have. Demo only: no real order goes to a shop and no money moves.</span>
              <div className="stack" style={{ gap: 6 }} role="radiogroup" aria-label="Where to order">
                <label className="option">
                  <input type="radio" name="where" checked={where === ""} onChange={() => { setWhere(""); setConfirming(false); }} />
                  <span>Cheapest shop for each <span className="muted">· {p.found} of {p.lines.length}</span></span>
                </label>
                {p.shops.map((s) => (
                  <label key={s.store} className="option">
                    <input type="radio" name="where" checked={where === s.store} onChange={() => { setWhere(s.store); setConfirming(false); }} />
                    <span>All at {s.store} <span className="muted">· {s.lines} of {p.lines.length}, {s.total.text}</span></span>
                  </label>
                ))}
              </div>
              <AccountPicker label="Paying with" value={paidFrom} onChange={setPaidFrom} accounts={accounts} />
              {!confirming
                ? <button type="button" disabled={busy || !paidFrom} onClick={() => setConfirming(true)}>Buy it for me</button>
                : (
                  <div className="card confirm" role="dialog" aria-label="Place a demo order" style={{ display: "grid", gap: 8 }}>
                    <b>Place a demo order?</b>
                    <span>{where ? `Everything ${where} has, for ${p.shops.find((s) => s.store === where)?.total.text}` : `The ${p.found} items the shops have, at the cheapest shop for each`}, paid from {accounts.find((a) => a.id === paidFrom)?.label ?? "the account picked"}.</span>
                    <span className="muted" style={{ fontSize: 13 }}>The payment is recorded under Groceries so the budget shows it. You can cancel it.</span>
                    <div className="row" style={{ padding: 0, gap: 8, justifyContent: "flex-start" }}>
                      <button type="button" disabled={busy} onClick={placeOrder}>{busy ? "Placing…" : "Place the demo order"}</button>
                      <button type="button" className="quiet" disabled={busy} onClick={() => setConfirming(false)}>Not now</button>
                    </div>
                  </div>
                )}
            </section>
          )}

          <form className="card" style={{ gap: 10 }} onSubmit={bought}>
            <span className="card-title">Bought them yourself?</span>
            <span className="muted">Pay on the shop&apos;s site or in store, then record what you paid. It counts toward this month&apos;s groceries.</span>
            <div className="row" style={{ padding: 0, gap: 8 }}>
              <input inputMode="decimal" aria-label="Amount paid" placeholder="Amount" value={paid.amount}
                onChange={(e) => setPaid({ ...paid, amount: e.target.value })} style={{ flex: 1 }} />
              <input aria-label="Shop" placeholder="Shop (optional)" value={paid.store} maxLength={80}
                onChange={(e) => setPaid({ ...paid, store: e.target.value })} style={{ flex: 1 }} />
            </div>
            <AccountPicker label="Paid with" value={paidFrom} onChange={setPaidFrom} accounts={accounts} />
            <button type="submit" disabled={busy || !paid.amount.trim() || !paidFrom || !!recorded}>{recorded ? "Recorded ✓" : "Record the payment"}</button>
            {recorded && <div className="sent-note" role="status">{recorded.text} <button type="button" className="text" disabled={busy} onClick={undo}>Undo</button></div>}
          </form>
        </>
      )}
      <p className="trust" style={{ textAlign: "center" }}>{TRUST}</p>
    </div>
  );
}
