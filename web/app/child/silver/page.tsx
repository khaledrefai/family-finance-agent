"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { cur } from "@/lib/api";
import { useLiveEvents } from "@/lib/live-stream";
import { showSaved } from "@/lib/saved";
import { priceDay, Silver, silverApi } from "@/lib/silver";
import { Loading } from "../../ui";
import { useSession } from "../../use-session";
import { BuddySays, GoalJar, SilverCoin } from "../kid-ui";

// My silver jar (khaled 2026-12-31: encourage kids to save by buying a silver ounce). I move some of my wallet into
// the jar, a little at a time, and can take it back. When it holds one ounce at today's price, a parent buys the coin
// and it shows here as mine. Every number comes from the core. The words are about the saving habit: the price goes
// up and down, and the app never says silver is a way to get rich. Adam (6 to 9) gets bigger type and fewer words.
const QUICK = [5, 10, 20];

export default function SilverPage() {
  const { me } = useSession("CHILD");
  const [silver, setSilver] = useState<Silver | null>(null);
  const [amount, setAmount] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [takeOut, setTakeOut] = useState(false);

  const load = useCallback(() => {
    silverApi.mine().then(setSilver).catch((e) => setError((e as Error).message));
  }, []);
  useEffect(() => {
    if (me) load();
  }, [me, load]);
  useLiveEvents(["WALLET_CHANGED"], load, !!me);

  async function move(value: string, out = false) {
    if (busy || !value) return;
    setBusy(true);
    try {
      const s = out ? await silverApi.takeBack(value) : await silverApi.save(value);
      setSilver(s);
      setAmount("");
      setError(null);
      showSaved(out ? `${cur()} ${value} back in your wallet` : `${cur()} ${value} in your silver jar`);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  if (!me) return <Loading />;
  const young = me.ageBand === "CHILD_6_9";
  const s = silver;
  const jar = s?.jar ?? null;
  const walletMinor = s?.wallet.minor ?? 0;

  return (
    <div className={`stack${young ? " young" : ""}`}>
      <header className="kid-head">
        <Link href="/child" className="text" aria-label="Back to Home">‹ Home</Link>
        <h1 style={{ flex: 1 }}>My silver jar</h1>
      </header>

      {!s && !error && <p className="muted">Opening your jar…</p>}
      {error && <p className="error" role="alert">{error}</p>}

      {s && (
        <>
          <section className="card" style={{ display: "flex", gap: 14, alignItems: "center" }}>
            <SilverCoin size={young ? 84 : 72} />
            <div style={{ flex: 1, display: "grid", gap: 2 }}>
              <p className="card-title" style={{ margin: 0 }}>A 1-ounce silver coin</p>
              {s.price ? (
                <>
                  <p className="goal-pct" style={{ margin: 0, fontSize: "1.5rem" }}>{s.price.perOunce.text}</p>
                  <p className="muted" style={{ margin: 0, fontSize: 14 }}>
                    {s.price.sample ? "Sample price" : "Price"} from {priceDay(s.price.asOf)} · about {s.ounceGrams} grams of silver
                  </p>
                </>
              ) : (
                <p className="muted" style={{ margin: 0 }}>Ask a parent to put in today&apos;s silver price.</p>
              )}
            </div>
          </section>

          {s.ounces > 0 && (
            <section className="card" style={{ display: "grid", gap: 6 }} aria-label="My silver coins">
              <p className="label" style={{ margin: 0 }}>My silver</p>
              <p className="card-title" style={{ margin: 0 }}>
                {s.ounces === 1 ? "1 silver coin" : `${s.ounces} silver coins`}
                {s.coinsValue ? ` · worth about ${s.coinsValue.text} today` : ""}
              </p>
              {!young && <p className="muted" style={{ margin: 0, fontSize: 14 }}>{s.note}</p>}
            </section>
          )}

          <section className="card goal-card">
            <GoalJar percent={jar?.percent ?? 0} size={young ? 150 : 128} />
            <div className="goal-info">
              <p className="label">In my silver jar</p>
              <p className="goal-pct">{jar ? `${jar.percent}%` : "0%"}</p>
              <p className="muted">
                {jar?.saved.text ?? `${cur()} 0`}{jar?.target ? ` of ${jar.target.text}` : ""}
              </p>
            </div>
            <p className="goal-plan">
              {jar?.ready
                ? "Your jar is full! A parent can buy your silver coin now. They will see it on Family."
                : jar?.left && jar.weeksLeft !== null
                  ? `${jar.left.text} to go. That's about ${jar.weeksLeft} ${jar.weeksLeft === 1 ? "week" : "weeks"} of your pocket money.`
                  : !jar && s.weeksForOne !== null
                    ? `That's about ${s.weeksForOne} weeks of your pocket money. Put a little in each week and watch it fill up.`
                    : "Put a little in each week and watch it fill up."}
            </p>
          </section>

          {!jar?.ready && (
            <section className="panel" aria-label="Put money in my silver jar">
              <strong>{takeOut ? "Take money back out" : "Put money in"}</strong>
              <p className="muted" style={{ margin: 0 }}>
                {takeOut ? `In the jar: ${jar?.saved.text ?? `${cur()} 0`}` : `In my wallet: ${s.wallet.text}`}
              </p>
              {!takeOut && (
                <div className="chips" style={{ marginBottom: 0 }}>
                  {QUICK.filter((q) => q * 100 <= walletMinor).map((q) => (
                    <button key={q} type="button" className="chip" disabled={busy} onClick={() => move(String(q))}>
                      {cur()} {q}
                    </button>
                  ))}
                </div>
              )}
              <form onSubmit={(e) => { e.preventDefault(); move(amount.trim(), takeOut); }} style={{ display: "grid", gap: 8 }}>
                <label>
                  {takeOut ? "How much back?" : "Or type how much"} ({cur()})
                  <input inputMode="decimal" placeholder="15" value={amount} onChange={(e) => setAmount(e.target.value)} />
                </label>
                <button type="submit" disabled={busy || !amount.trim()}>
                  {busy ? "Moving…" : takeOut ? "Back to my wallet" : "Put it in my silver jar"}
                </button>
              </form>
              {(jar?.saved.minor ?? 0) > 0 && (
                <button type="button" className="text" style={{ justifySelf: "start" }} onClick={() => { setTakeOut(!takeOut); setAmount(""); }}>
                  {takeOut ? "Put money in instead" : "Need some back? Take money out"}
                </button>
              )}
            </section>
          )}

          <BuddySays>
            <p>
              {young
                ? "Silver is a shiny metal. Its price goes up and down. Saving a little each week is the big win!"
                : "Silver's price changes every day, up and down, so think of your coin as something you keep for a long time. The real win is the habit: a little in the jar every week."}
            </p>
            <Link href="/child/learn?lesson=silver" className="link">Learn about silver</Link>
          </BuddySays>
          <p className="muted" style={{ fontSize: 13 }}>Demo money: no real money moves. A parent buys the real coin.</p>
        </>
      )}
    </div>
  );
}
