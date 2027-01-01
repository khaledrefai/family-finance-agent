"use client";

import { useCallback, useEffect, useState } from "react";
import { cur } from "@/lib/api";
import { useLiveEvents } from "@/lib/live-stream";
import { showSaved } from "@/lib/saved";
import { priceDay, Silver, silverApi } from "@/lib/silver";
import { Progress } from "../../ui";

// Kids' silver jars on Family. Each kid fills their own jar from their wallet; when it's full, a parent buys a
// 1-ounce coin outside the app and records it here (the jar pays, anything left goes back to the kid's wallet).
// A parent can also type the shop's price for one coin. The app never says when to buy or that silver will go up.
export function KidsSilver() {
  const [kids, setKids] = useState<Silver[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [buying, setBuying] = useState<string | null>(null);
  const [paid, setPaid] = useState("");
  const [pricing, setPricing] = useState(false);
  const [price, setPrice] = useState("");
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => {
    silverApi.family().then(setKids).catch(() => setKids(null));
  }, []);
  useEffect(load, [load]);
  useLiveEvents(["WALLET_CHANGED"], load, true);

  async function bought(k: Silver) {
    if (busy || !paid.trim()) return;
    setBusy(true);
    try {
      await silverApi.bought(k.memberId, paid.trim());
      showSaved(`${k.name}'s silver coin is saved. +5 stars for ${k.name}`);
      setBuying(null);
      setPaid("");
      setError(null);
      load();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function savePrice() {
    if (busy || !price.trim()) return;
    setBusy(true);
    try {
      await silverApi.price(price.trim());
      showSaved("Silver price saved");
      setPricing(false);
      setPrice("");
      setError(null);
      load();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  if (!kids || kids.length === 0) return null;
  const p = kids[0].price;

  return (
    <section className="card" style={{ display: "grid", gap: 8 }} aria-label="Kids' silver jars">
      <p className="card-title" style={{ margin: 0 }}>Kids&apos; silver jars</p>
      <p className="muted" style={{ margin: 0 }}>
        Each child can save for a 1-ounce silver coin from their own pocket money. When a jar is full, buy the coin and
        mark it here. Silver prices go up and down, so this is about the saving habit, not a way to make money.
      </p>
      <p className="muted" style={{ margin: 0, fontSize: 14 }}>
        {p ? `One ounce: ${p.perOunce.text} (${p.sample ? "sample price" : "your price"} from ${priceDay(p.asOf)}). ` : "No silver price yet. "}
        <button type="button" className="text" onClick={() => setPricing(!pricing)}>Type the shop&apos;s price</button>
      </p>
      {pricing && (
        <form className="panel" onSubmit={(e) => { e.preventDefault(); savePrice(); }}>
          <label>
            Price of a 1-ounce silver coin today ({cur()})
            <input inputMode="decimal" placeholder="165" value={price} onChange={(e) => setPrice(e.target.value)} />
          </label>
          <button type="submit" disabled={busy || !price.trim()}>Save the price</button>
        </form>
      )}
      <div className="rows">
        {kids.map((k) => (
          <div className="row" key={k.memberId} style={{ display: "grid", gap: 4, padding: "8px 0" }}>
            <span>
              <b>{k.name}</b>
              {k.jar ? ` · ${k.jar.saved.text}${k.jar.target ? ` of ${k.jar.target.text}` : ""}` : " · no jar started"}
              {k.ounces > 0 ? ` · ${k.ounces === 1 ? "1 coin" : `${k.ounces} coins`}${k.coinsValue ? ` worth about ${k.coinsValue.text}` : ""}` : ""}
            </span>
            {k.jar && <Progress percent={k.jar.percent} label={`${k.jar.percent}% of a silver coin`} thin />}
            {k.jar?.ready && buying !== k.memberId && (
              <button type="button" style={{ justifySelf: "start" }} onClick={() => { setBuying(k.memberId); setPaid(k.jar?.target ? String(k.jar.target.minor / 100) : ""); }}>
                I bought {k.name}&apos;s coin
              </button>
            )}
            {k.jar && !k.jar.ready && k.jar.saved.minor > 0 && buying !== k.memberId && (
              <button type="button" className="text" style={{ justifySelf: "start" }} onClick={() => { setBuying(k.memberId); setPaid(""); }}>
                Bought it early? Mark it bought (you add the rest)
              </button>
            )}
            {buying === k.memberId && (
              <form className="panel" onSubmit={(e) => { e.preventDefault(); bought(k); }}>
                <label>
                  What did the coin cost? ({cur()})
                  <input inputMode="decimal" value={paid} onChange={(e) => setPaid(e.target.value)} />
                </label>
                <p className="muted" style={{ margin: 0, fontSize: 14 }}>
                  {k.name}&apos;s jar pays first. Anything left goes back to {k.name}&apos;s wallet.
                </p>
                <div className="row" style={{ padding: 0, gap: 8 }}>
                  <button type="submit" disabled={busy || !paid.trim()}>Save the coin</button>
                  <button type="button" className="quiet" onClick={() => setBuying(null)}>Cancel</button>
                </div>
              </form>
            )}
          </div>
        ))}
      </div>
      {error && <p className="error" role="alert">{error}</p>}
    </section>
  );
}
