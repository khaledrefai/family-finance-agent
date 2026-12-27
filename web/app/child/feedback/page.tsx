"use client";

import Link from "next/link";
import { useState } from "react";
import { feedbackApi, KID_LIKES } from "@/lib/feedback";
import { showSaved } from "@/lib/saved";
import { BuddySays, Camel } from "../kid-ui";
import { Loading } from "../../ui";
import { useSession } from "../../use-session";

// A kid tells the camel what they think: one of three faces (saved as 1, 3 or 5), their favourite part, and an
// optional line. Short and playful; a kid can send it again another day.
const FACES: { rating: number; label: string; mouth: string }[] = [
  { rating: 1, label: "Not really", mouth: "M15 31 Q22 25 29 31" },
  { rating: 3, label: "It's OK", mouth: "M15 29 H29" },
  { rating: 5, label: "I love it!", mouth: "M14 26 Q22 35 30 26" },
];

function Face({ mouth }: { mouth: string }) {
  return (
    <svg viewBox="0 0 44 44" aria-hidden="true">
      <circle cx="22" cy="22" r="20" fill="var(--kid-sand, #f4d9a6)" stroke="var(--kid-line, #1a2340)" strokeWidth="2" />
      <circle cx="15" cy="18" r="2.5" fill="var(--kid-line, #1a2340)" />
      <circle cx="29" cy="18" r="2.5" fill="var(--kid-line, #1a2340)" />
      <path d={mouth} fill="none" stroke="var(--kid-line, #1a2340)" strokeWidth="2.5" strokeLinecap="round" />
    </svg>
  );
}

export default function KidFeedbackPage() {
  const { me } = useSession("CHILD");
  const [rating, setRating] = useState(0);
  const [liked, setLiked] = useState<string | null>(null);
  const [comment, setComment] = useState("");
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (!me) return <Loading />;
  const young = me.ageBand === "CHILD_6_9";

  async function send(e: React.FormEvent) {
    e.preventDefault();
    if (!rating) { setError("Tap a face first."); return; }
    setBusy(true);
    try {
      await feedbackApi.give(rating, comment, "/child/feedback", liked);
      setSent(true);
      showSaved("Sent. Thank you.");
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  if (sent) {
    return (
      <div className={`stack${young ? " young" : ""}`}>
        <section className="card camel-welcome" role="status">
          <Camel size={young ? 96 : 84} />
          <div>
            <p className="card-title" style={{ margin: 0 }}>Thank you, {me.displayName}!</p>
            <p style={{ margin: "6px 0 10px" }}>The camel read it. It helps make the app better for kids like you.</p>
            <Link href="/child" className="link">Back home</Link>
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className={`stack${young ? " young" : ""}`}>
      <Link href="/child" className="link">‹ Home</Link>
      <BuddySays>
        <p style={{ margin: 0 }}><b>Tell the camel what you think!</b> There are no wrong answers.</p>
      </BuddySays>
      <form className="card" onSubmit={send} style={{ gap: 16 }}>
        <fieldset className="q">
          <legend>How do you like the app?</legend>
          <div className="faces" role="group">
            {FACES.map((f) => (
              <button key={f.rating} type="button" aria-pressed={rating === f.rating}
                onClick={() => { setRating(f.rating); setError(null); }}>
                <Face mouth={f.mouth} />
                {f.label}
              </button>
            ))}
          </div>
        </fieldset>
        <fieldset className="q">
          <legend>What do you like best?</legend>
          <div className="chips">
            {KID_LIKES.map(([k, label]) => (
              <button key={k} type="button" className={`chip${liked === k ? " on" : ""}`} aria-pressed={liked === k}
                onClick={() => setLiked(liked === k ? null : k)}>{label}</button>
            ))}
          </div>
        </fieldset>
        <label>
          What should the camel make better? (you can skip this)
          <textarea value={comment} maxLength={500} onChange={(e) => setComment(e.target.value)}
            placeholder={young ? "Tell me here" : "An idea, or something that was hard"} />
        </label>
        <button type="submit" disabled={busy}>{busy ? "Sending…" : "Send to the camel"}</button>
        {error && <p className="error" role="alert" style={{ margin: 0 }}>{error}</p>}
      </form>
    </div>
  );
}
