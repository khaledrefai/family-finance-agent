"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { aed, api, ConnectedApp, connectApi, MemberView, plain, cur } from "@/lib/api";
import { FamilyRule, rulesApi } from "@/lib/live";
import { COUNTRIES } from "@/lib/place";
import { FoodProfile, mealsApi } from "@/lib/meals";
import { kids } from "@/lib/sample";
import { KidMonth, summaryApi } from "@/lib/summary";
import { KidLessons, lessonsApi } from "@/lib/lessons";
import { KidsSilver } from "./silver";
import { AgentChat } from "../../agent-chat";
import { MemberForm } from "../../member-form";
import { NotifyCard } from "../../live-ui";
import { Loading, Masthead, Progress } from "../../ui";
import { useSession } from "../../use-session";
import { savedNote } from "@/lib/saved";

// Family: who is in it, the rules the app checks on every request, food profiles, and notifications.
// Members and rules are live. A parent writes a rule in their own words; the agent drafts it, and it only
// counts once a parent presses Turn on here. Each kid's goal comes from their own month page (the demo family
// keeps its sample goals). Parents can add the other parent or a child here, the same way as in setup.
const AGE: Record<string, string> = { CHILD_6_9: "6 to 9", PRETEEN_10_12: "10 to 12", TEEN_13_17: "13 to 17" };

export default function FamilyPage() {
  const { me, logout } = useSession("PARENT");
  const [members, setMembers] = useState<MemberView[]>([]);
  const [rules, setRules] = useState<FamilyRule[] | null>(null);
  const [ruleNote, setRuleNote] = useState<string | null>(null);
  const [kidPages, setKidPages] = useState<Record<string, KidMonth>>({});
  const [adding, setAdding] = useState<"PARENT" | "CHILD" | null>(null);
  const [learning, setLearning] = useState<KidLessons[] | null>(null);

  const loadRules = () => rulesApi.list().then(setRules).catch(() => setRules([]));
  const loadMembers = () => api.members().then((all) => {
    setMembers(all);
    all.filter((m) => m.role === "CHILD").forEach((m) =>
      summaryApi.kid(null, m.id).then((k) => setKidPages((p) => ({ ...p, [m.id]: k }))).catch(() => {}));
  }).catch(() => {});
  useEffect(() => {
    if (!me) return;
    loadMembers();
    loadRules();
    lessonsApi.family().then(setLearning).catch(() => setLearning(null));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [me]);

  async function turnOn(r: FamilyRule) {
    try {
      const on = await rulesApi.confirm(r.id);
      setRuleNote(savedNote(on.replaces.length ? `On. It replaces "${on.replaces.join('", "')}".` : `On. "${on.label}" is checked from now on.`));
      await loadRules();
    } catch (err) {
      setRuleNote((err as Error).message);
    }
  }

  async function turnOff(r: FamilyRule) {
    try {
      await rulesApi.off(r.id);
      setRuleNote(savedNote(r.status === "DRAFT" ? "Draft removed." : `Off. "${r.label}" is no longer checked.`));
      await loadRules();
    } catch (err) {
      setRuleNote((err as Error).message);
    }
  }

  if (!me) return <Loading />;

  return (
    <div className="stack">
      <Masthead title="Family" sub={`${me.familyName} · ${members.length || "…"} members`} />

      <section className="card" style={{ paddingTop: 4, paddingBottom: 4 }}>
        <div className="rows">
          {members.map((m) => {
            const kid = me.demo ? kids[m.displayName] : undefined;
            const page = kidPages[m.id];
            const goalLine = kid
              ? `${kid.goal[0].toUpperCase()}${kid.goal.slice(1)}: ${aed(kid.savedMinor)} of ${plain(kid.goalMinor)}, ${kid.percent}%`
              : page?.goalName && page.goalTarget
                ? `${page.goalName}: ${page.goalSaved?.text ?? `${cur()} 0`} of ${page.goalTarget.text.replace(`${cur()} `, "")}, ${page.goalPercent ?? 0}%`
                : "No goal yet";
            const percent = kid?.percent ?? (page?.goalName ? page.goalPercent ?? 0 : null);
            return (
              <div className="row" key={m.id} style={{ alignItems: "center", gap: 12, padding: "10px 0" }}>
                <span aria-hidden="true" style={{ flex: "none", width: 40, height: 40, borderRadius: 99, display: "grid", placeItems: "center", background: "var(--rule-soft)", fontWeight: 600 }}>
                  {m.displayName[0]}
                </span>
                <span style={{ flex: 1, fontSize: 15 }}>
                  <b>{m.displayName}</b> · {m.role === "PARENT" ? "parent" : `${AGE[m.ageBand] ?? "child"}${kid ? ` · ${kid.weekly}` : ""}`}
                  <br />
                  <span className="muted">
                    {m.id === me.memberId
                      ? "You"
                      : m.role === "PARENT"
                        ? "Decides anything you ask for"
                        : goalLine}
                  </span>
                  {m.role === "CHILD" && percent !== null && (
                    <span style={{ display: "block", marginTop: 4 }}>
                      <Progress percent={percent} label={`${percent} percent of the goal`} thin />
                    </span>
                  )}
                  {m.role === "CHILD" && m.username && <KidLogin kid={m} demo={me.demo} />}
                </span>
                {m.role === "CHILD" && (
                  <Link href={`/parent/money/pocket?kid=${m.id}`} className="chip" style={{ flex: "none", textDecoration: "none" }}>
                    Give pocket money
                  </Link>
                )}
              </div>
            );
          })}
        </div>
      </section>
      {adding ? (
        <MemberForm role={adding} onCancel={() => setAdding(null)} onAdded={() => { setAdding(null); loadMembers(); }} />
      ) : (
        <div className="actions" style={{ marginTop: -8 }}>
          {members.filter((m) => m.role === "PARENT").length < 2 && (
            <button type="button" className="quiet" onClick={() => setAdding("PARENT")}>Add the other parent</button>
          )}
          <button type="button" className="quiet" onClick={() => setAdding("CHILD")}>Add a child</button>
        </div>
      )}

      {learning && learning.length > 0 && (
        <section className="card" style={{ display: "grid", gap: 8 }} aria-label="What the kids are learning">
          <p className="card-title" style={{ margin: 0 }}>What the kids are learning</p>
          <p className="muted" style={{ margin: 0 }}>
            Seven one-minute money lessons in the kids&apos; Learn tab: needs and wants, saving first, waiting a day, comparing prices, small spends, sharing and saving for a silver coin.
          </p>
          <div className="rows">
            {learning.map((k) => (
              <div className="row" key={k.memberId} style={{ display: "grid", gap: 4, padding: "8px 0" }}>
                <span><b>{k.name}</b> · {k.done} of {k.total} lessons done</span>
                <Progress percent={k.total ? Math.round((k.done / k.total) * 100) : 0} label={`${k.done} of ${k.total} lessons`} thin />
                <span className="muted" style={{ fontSize: 14 }}>
                  {k.finished.length ? `Finished: ${k.finished.join(", ")}` : "Not started yet. Try one together."}
                </span>
              </div>
            ))}
          </div>
        </section>
      )}

      <KidsSilver />

      <section className="stack" style={{ gap: 10 }}>
        <div className="row" style={{ padding: 0, alignItems: "baseline" }}>
          <h2 className="first">Family rules</h2>
          <span className="muted">Checked by the app on every request</span>
        </div>
        {rules === null && <p className="muted">Loading the rules…</p>}
        {rules?.length === 0 && <p className="empty">No rules yet. Write one below, like &quot;no energy drinks for the kids&quot;.</p>}
        {rules?.map((r) => {
          const on = r.status === "ACTIVE";
          return (
            <div key={r.id} className={`draft${on ? " done" : ""}`}>
              {!on && <p className="muted">Drafted from what you wrote. Not checked until you turn it on.</p>}
              <div className="row" style={{ padding: 0 }}>
                <span>&ldquo;{r.label}&rdquo;</span>
                {on && <span className="confirmed">On</span>}
              </div>
              <div className="typed">
                {r.chips.map((t) => (
                  <span key={t}>{t}</span>
                ))}
              </div>
              <div style={{ display: "flex", gap: 8, marginTop: 4 }}>
                {!on && <button onClick={() => turnOn(r)}>Turn on</button>}
                <button className={on ? "text" : "quiet"} onClick={() => turnOff(r)}>{on ? "Turn off" : "Remove"}</button>
              </div>
            </div>
          );
        })}
        {ruleNote && <p className="muted" role="status">{ruleNote}</p>}
        <AgentChat
          title="Write a rule in your own words"
          placeholder="No energy drinks for the kids"
          suggestions={["No energy drinks for the kids", `Anything over ${cur()} 100 needs me`,
            `${members.find((m) => m.role === "CHILD")?.displayName ?? "The kids"}: snacks up to ${cur()} 50 a month`]}
          source="The app checks the typed rule on every request. The AI only reads your words."
          onReply={loadRules}
        />
      </section>

      <NotifyCard parent />

      <FoodProfiles />

      <h2>Settings</h2>
      <section className="card" aria-label="Settings" style={{ paddingTop: 4, paddingBottom: 4 }}>
        <div className="rows">
          <Link href="/parent/family/place" className="row calc-link">
            <span>Country and currency
              <span className="muted" style={{ display: "block" }}>{COUNTRIES.find((c) => c.code === me.country)?.name ?? me.country} · {me.currency}</span>
            </span>
            <span aria-hidden="true">›</span>
          </Link>
          <Link href="/parent/plan/start-over" className="row calc-link">
            <span>Start over from real balances<span className="muted" style={{ display: "block" }}>When the app and the bank don&apos;t agree</span></span>
            <span aria-hidden="true">›</span>
          </Link>
          <Link href={me.demo ? "/feedback" : "/parent/feedback"} className="row calc-link">
            <span>Tell us what you think<span className="muted" style={{ display: "block" }}>7 short questions, about two minutes</span></span>
            <span aria-hidden="true">›</span>
          </Link>
          <button type="button" className="text" style={{ justifySelf: "start", paddingLeft: 0 }} onClick={logout}>Log out</button>
        </div>
      </section>

      <ConnectedApps />
    </div>
  );
}

// Claude or ChatGPT connected with a family login (the /connect page). A parent sees and can switch off every one
// in the family, including a child's; the assistant's access stops at once.
function ConnectedApps() {
  const [apps, setApps] = useState<ConnectedApp[] | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const load = () => connectApi.connections().then(setApps).catch(() => setApps([]));
  useEffect(() => { load(); }, []);
  if (apps === null) return null;
  return (
    <>
      <h2>Claude and ChatGPT</h2>
      <section className="card" aria-label="Claude and ChatGPT">
        {apps.length === 0 ? (
          <p className="muted" style={{ margin: 0 }}>
            Nothing is connected. To use the app from Claude or ChatGPT, add <strong>{typeof window === "undefined" ? "" : window.location.origin}/family/mcp</strong> as
            a connector there and log in when it asks. Children under 13 use this app instead.
          </p>
        ) : (
          <div className="rows">
            {apps.map((a) => (
              <div key={a.id} className="row">
                <span>{a.app} as {a.memberName}
                  <span className="muted" style={{ display: "block" }}>Last used {new Date(a.lastUsedAt).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" })}</span>
                </span>
                <button type="button" className="quiet" onClick={() => connectApi.disconnect(a.id)
                  .then(() => { setNote(`${a.app} is disconnected`); load(); })
                  .catch((e) => setNote((e as Error).message))}>Disconnect</button>
              </div>
            ))}
          </div>
        )}
        {note && <p className="muted" role="status">{note}</p>}
      </section>
    </>
  );
}

// A kid's login name, and a new password from a parent when the kid forgets theirs. The old password is never
// shown (the app can't read it); the parent types a new one and tells the kid. The demo family keeps demo1234.
function KidLogin({ kid, demo }: { kid: MemberView; demo: boolean }) {
  const [open, setOpen] = useState(false);
  const [pw, setPw] = useState("");
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (pw.length < 6) {
      setNote("At least 6 characters.");
      return;
    }
    setBusy(true);
    try {
      await api.setKidPassword(kid.id, pw);
      setOpen(false);
      setNote(savedNote(`Saved. ${kid.displayName} logs in with ${kid.username} and the new password.`));
      setPw("");
    } catch (err) {
      setNote((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <span style={{ display: "grid", gap: 6, marginTop: 6, fontSize: 14 }}>
      <span>
        Login name: <b>{kid.username}</b>
        {!open && (
          <>
            {" · "}
            <button type="button" className="text" style={{ padding: 0, fontSize: 14 }}
              onClick={() => { setOpen(true); setNote(null); }}>
              Set a new password
            </button>
          </>
        )}
      </span>
      {open && (
        <form onSubmit={save} style={{ display: "grid", gap: 6 }}>
          <label style={{ fontSize: 14 }}>
            New password for {kid.displayName}
            <input value={pw} onChange={(e) => setPw(e.target.value)} autoComplete="new-password" spellCheck={false}
              autoCapitalize="none" maxLength={72} minLength={6} placeholder="At least 6 characters" />
          </label>
          <span className="muted" style={{ fontSize: 13 }}>
            {demo
              ? "In the demo family the kids keep demo1234, so everyone can try the demo."
              : `Shown as you type, so you can tell ${kid.displayName}. The old password stops working.`}
          </span>
          <span className="actions">
            <button type="submit" disabled={busy}>{busy ? "Saving…" : "Save password"}</button>
            <button type="button" className="text" onClick={() => { setOpen(false); setPw(""); setNote(null); }}>Cancel</button>
          </span>
        </form>
      )}
      {note && <span className="muted" role="status">{note}</span>}
    </span>
  );
}

// Who eats what: halal, vegetarian, vegan and foods someone doesn't like, used by the weekly dinners. Allergies are
// family rules above, so one "no peanuts for Adam" covers ask-to-buy and dinners.
function FoodProfiles() {
  const [profiles, setProfiles] = useState<FoodProfile[] | null>(null);
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState<Record<string, { halal: boolean; vegetarian: boolean; vegan: boolean; dislikes: string }>>({});
  const [note, setNote] = useState<string | null>(null);

  useEffect(() => {
    mealsApi.board().then((b) => setProfiles(b.profiles)).catch(() => setProfiles([]));
  }, []);

  function edit() {
    const d: typeof draft = {};
    profiles?.forEach((p) => { d[p.memberId] = { halal: p.halal, vegetarian: p.vegetarian, vegan: p.vegan, dislikes: p.dislikes.join(", ") }; });
    setDraft(d);
    setEditing(true);
    setNote(null);
  }

  async function save() {
    try {
      const next = await mealsApi.profiles(Object.entries(draft).map(([memberId, v]) => ({ memberId, ...v })));
      setProfiles(next);
      setEditing(false);
      setNote(savedNote("Saved. The weekly dinners follow it from now on."));
    } catch (e) {
      setNote((e as Error).message);
    }
  }

  const set = (id: string, change: Partial<(typeof draft)[string]>) => setDraft((d) => ({ ...d, [id]: { ...d[id], ...change } }));

  return (
    <section className="card" id="food" style={{ display: "grid", gap: 8 }}>
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">Food profiles</span>
        {!editing && profiles && profiles.length > 0 && <button type="button" className="text" onClick={edit}>Change</button>}
      </div>
      {profiles === null && <p className="muted">Loading…</p>}
      {!editing && profiles?.map((p) => (
        <p key={p.memberId} style={{ fontSize: 14, margin: 0 }}>
          <b>{p.name}</b>: {describe(p)}
        </p>
      ))}
      {editing && profiles?.map((p) => (
        <fieldset key={p.memberId} className="food-edit">
          <legend><b>{p.name}</b></legend>
          <div className="chips" style={{ marginBottom: 0 }}>
            {(["halal", "vegetarian", "vegan"] as const).map((k) => (
              <button key={k} type="button" className={`chip${draft[p.memberId]?.[k] ? " on" : ""}`} aria-pressed={!!draft[p.memberId]?.[k]}
                onClick={() => set(p.memberId, k === "vegan" && !draft[p.memberId]?.vegan ? { vegan: true, vegetarian: true } : { [k]: !draft[p.memberId]?.[k] })}>
                {k[0].toUpperCase() + k.slice(1)}
              </button>
            ))}
          </div>
          <label style={{ fontSize: 14 }}>
            Doesn&apos;t like
            <input value={draft[p.memberId]?.dislikes ?? ""} placeholder="mushrooms, olives" maxLength={200}
              onChange={(e) => set(p.memberId, { dislikes: e.target.value })} />
          </label>
          {p.allergies.length > 0 && <span className="muted" style={{ fontSize: 13 }}>Allergy rule: no {p.allergies.join(", ")}</span>}
        </fieldset>
      ))}
      {editing && (
        <div className="actions">
          <button type="button" onClick={save}>Save food profiles</button>
          <button type="button" className="text" onClick={() => setEditing(false)}>Cancel</button>
        </div>
      )}
      {note && <p className="muted" role="status" style={{ margin: 0 }}>{note}</p>}
      <p className="muted" style={{ margin: 0 }}>
        Used for the weekly dinners; allergies are family rules, used for ask-to-buy too. The app flags food but never certifies it:
        always check the halal mark and the pack label.
      </p>
    </section>
  );
}

function describe(p: FoodProfile): string {
  const parts: string[] = [];
  if (p.halal) parts.push("halal");
  if (p.vegan) parts.push("vegan");
  else if (p.vegetarian) parts.push("vegetarian");
  p.allergies.forEach((a) => parts.push(`no ${a} (allergy rule)`));
  if (p.dislikes.length) parts.push(`doesn't like ${p.dislikes.join(", ")}`);
  return parts.length ? parts.join(", ") : "eats anything";
}
