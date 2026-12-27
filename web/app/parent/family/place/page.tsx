"use client";

import { useEffect, useState } from "react";
import { api, ApiError } from "@/lib/api";
import { How, placeApi, PlaceView, Preview } from "@/lib/place";
import { Back, Loading, Masthead } from "../../../ui";
import { useSession } from "../../../use-session";
import { savedNote } from "@/lib/saved";

// Country and currency (route /parent/family/place). A parent picks where the family lives and the currency it
// counts in. When the currency changes and amounts are already saved, the parent says what those numbers are:
//   "convert them": every saved amount is multiplied once by the rate the parent types (1 old = rate new)
//   "keep the numbers": they were typed in the new currency already, so only the label changes
// The core does the converting; this page only shows what a few amounts would become before saving.

const RADIO = { display: "flex", gap: 8, alignItems: "center" } as const;
const WHEN = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", year: "numeric" });

export default function PlacePage() {
  const { me } = useSession("PARENT");
  const [place, setPlace] = useState<PlaceView | null>(null);
  const [country, setCountry] = useState("");
  const [currency, setCurrency] = useState("");
  const [how, setHow] = useState<How | null>(null);
  const [rate, setRate] = useState("");
  const [preview, setPreview] = useState<Preview | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [said, setSaid] = useState<string | null>(null);

  useEffect(() => {
    if (!me) return;
    placeApi.get().then((p) => {
      setPlace(p);
      setCountry(p.country);
      setCurrency(p.currency);
    }).catch((e) => setError((e as Error).message));
  }, [me]);

  const changing = !!place && currency !== place.currency;
  const asks = changing && place!.hasAmounts; // amounts saved: the parent says what they are
  const ready = !!place && (country !== place.country || changing) && (!asks || how === "SAME_NUMBERS" || (how === "CONVERTED" && rate.trim() !== ""));

  // What a few amounts would become, once the parent has said how
  useEffect(() => {
    setPreview(null);
    if (!place || !asks || !how || (how === "CONVERTED" && !rate.trim())) return;
    const t = setTimeout(() => {
      placeApi.preview({ country, currency, how, rate: how === "CONVERTED" ? rate : undefined })
        .then((p) => { setPreview(p); setError(null); })
        .catch((e) => setError(e instanceof ApiError ? e.message : (e as Error).message));
    }, 400);
    return () => clearTimeout(t);
  }, [place, asks, how, rate, country, currency]);

  if (!me || (!place && !error)) return <Loading />;

  const pickCountry = (code: string) => {
    setCountry(code);
    const c = place?.countries.find((x) => x.code === code);
    if (c) setCurrency(c.currency); // the usual currency there; the parent can still pick another
    setSaid(null);
  };

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (!place) return;
    setBusy(true);
    try {
      const p = await placeApi.change({ country, currency, how: asks ? how ?? undefined : undefined,
        rate: asks && how === "CONVERTED" ? rate : undefined });
      await api.me(); // the whole app now shows the new currency
      setPlace(p);
      setHow(null);
      setRate("");
      setPreview(null);
      setError(null);
      const c = p.lastChange;
      setSaid(savedNote(c && c.how === "CONVERTED"
        ? `Done. Every saved amount was changed from ${c.fromCurrency} to ${c.toCurrency} at 1 ${c.fromCurrency} = ${c.rate} ${c.toCurrency}.`
        : c && c.how === "SAME_NUMBERS" && c.fromCurrency !== c.toCurrency
          ? `Done. The app now counts in ${c.toCurrency}. The numbers stayed the same.`
          : `Done. The family is now in ${p.countryName}.`));
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  const goesOutside = !(country === "AE" && currency === "AED");
  const last = place?.lastChange;

  return (
    <div className="stack">
      <Back href="/parent/family" label="Family" />
      <Masthead title="Country and currency" sub="Where your family lives and the money it counts in" />

      {place && (
        <section className="card" style={{ display: "grid", gap: 4 }}>
          <p className="muted">Now</p>
          <p style={{ margin: 0 }}><b>{place.countryName}</b> · {place.currencyName} ({place.currency})</p>
          {last && last.fromCurrency !== last.toCurrency && (
            <p className="muted" style={{ fontSize: 13, margin: 0 }}>
              {WHEN.format(new Date(last.changedAt))}: changed from {last.fromCurrency} to {last.toCurrency}
              {last.how === "CONVERTED" ? `, every saved amount converted at 1 ${last.fromCurrency} = ${last.rate} ${last.toCurrency}.`
                : ", the numbers kept as they were."}
            </p>
          )}
        </section>
      )}

      {place?.demo ? (
        <p className="card">The demo family stays in the UAE with dirhams. Start your own family to try another country or currency.</p>
      ) : place && (
        <form className="panel" onSubmit={save}>
          <label>
            Country
            <select value={country} onChange={(e) => pickCountry(e.target.value)}>
              {place.countries.map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}
            </select>
          </label>
          <label>
            Currency
            <select value={currency} onChange={(e) => { setCurrency(e.target.value); setSaid(null); }}>
              {place.currencies.map((c) => <option key={c.code} value={c.code}>{c.name} ({c.code})</option>)}
            </select>
          </label>
          <p className="muted" style={{ fontSize: 13, margin: 0 }}>
            Kuwaiti dinar, Bahraini dinar, Omani rial and Jordanian dinar aren&apos;t offered yet: they use 3 decimal places.
          </p>

          {asks && (
            <fieldset style={{ border: 0, padding: 0, margin: 0, display: "grid", gap: 6 }}>
              <legend style={{ padding: 0 }}><b>Your saved amounts are in {place.currency}. What should happen to them?</b></legend>
              <label style={RADIO}>
                <input type="radio" name="how" checked={how === "CONVERTED"} onChange={() => setHow("CONVERTED")} style={{ width: "auto" }} />
                Convert them to {currency} at a rate I type
              </label>
              {how === "CONVERTED" && (
                <label>
                  1 {place.currency} is how many {currency}?
                  <input inputMode="decimal" value={rate} onChange={(e) => setRate(e.target.value)} placeholder="Your bank's rate, like 0.22" />
                </label>
              )}
              <label style={RADIO}>
                <input type="radio" name="how" checked={how === "SAME_NUMBERS"} onChange={() => setHow("SAME_NUMBERS")} style={{ width: "auto" }} />
                They are already in {currency}: keep the numbers
              </label>
            </fieldset>
          )}

          {preview && preview.lines.length > 0 && (
            <div className="rows" aria-label="What changes">
              {preview.lines.map((l) => (
                <div className="row" key={l.what}><span>{l.what}: {l.before.text}</span><b>{l.after.text}</b></div>
              ))}
            </div>
          )}
          {asks && how === "CONVERTED" && (
            <p className="muted" style={{ fontSize: 13, margin: 0 }}>
              Everything saved is converted once at this rate: income, bills, budgets, goals, accounts, payments and the kids&apos;
              money. Saved dinner and outing plans and waiting suggestions are cleared, because their prices can&apos;t be converted.
            </p>
          )}

          {goesOutside && (
            <div className="card-warn" style={{ display: "grid", gap: 4 }}>
              <b>Only for the UAE with dirhams, for now</b>
              <ul className="plain-list" style={{ margin: 0 }}>
                {(place.uaeOnly.length ? place.uaeOnly : [
                  "Price search (it looks in UAE shops)",
                  "Family outings and events (UAE places)",
                  "Weekly dinners and the shopping list (UAE supermarket prices)",
                  "The daily gold price (you can type your own price instead)",
                  "Starting budgets, pocket money and school terms are suggested from UAE families: check them",
                ]).map((u) => <li key={u}>{u}</li>)}
              </ul>
            </div>
          )}

          {error && <p className="error" role="alert">{error}</p>}
          <button type="submit" disabled={busy || !ready}>{busy ? "Saving…" : "Save"}</button>
          {said && <p className="muted" role="status">{said}</p>}
        </form>
      )}
      {!place && error && <p className="error" role="alert">{error}</p>}
    </div>
  );
}
