"use client";

import { useEffect, useState } from "react";
import { api, connectApi, getToken, Me, setToken } from "@/lib/api";

// Connecting Claude or ChatGPT (OAuth). The assistant sends the person here; they log in with their own app login
// and press Allow. The assistant then acts as them, with the same roles as the app. Their password never leaves
// this page. Kids under 13 are sent back to the app, and Claude is for 18 and over (the core checks both).
interface Ask {
  clientId: string;
  redirectUri: string;
  codeChallenge: string;
  codeChallengeMethod: string;
  state: string | null;
}

function readAsk(): Ask | string {
  const q = new URLSearchParams(window.location.search);
  if (q.get("response_type") !== "code") return "This connection link isn't complete. Start again from Claude or ChatGPT.";
  const clientId = q.get("client_id");
  const redirectUri = q.get("redirect_uri");
  const codeChallenge = q.get("code_challenge");
  if (!clientId || !redirectUri || !codeChallenge) {
    return "This connection link isn't complete. Start again from Claude or ChatGPT.";
  }
  return { clientId, redirectUri, codeChallenge, codeChallengeMethod: q.get("code_challenge_method") ?? "S256", state: q.get("state") };
}

function back(ask: Ask, params: Record<string, string>) {
  const url = new URL(ask.redirectUri);
  Object.entries(params).forEach(([k, v]) => url.searchParams.set(k, v));
  if (ask.state) url.searchParams.set("state", ask.state);
  window.location.href = url.toString();
}

export default function ConnectPage() {
  const [ask, setAsk] = useState<Ask | null>(null);
  const [app, setApp] = useState<string | null>(null);
  const [me, setMe] = useState<Me | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const a = readAsk();
    if (typeof a === "string") {
      setProblem(a);
      return;
    }
    setAsk(a);
    connectApi.client(a.clientId, a.redirectUri).then((c) => setApp(c.clientName)).catch((e) => setProblem((e as Error).message));
    if (getToken()) api.me().then(setMe).catch(() => setToken(null));
  }, []);

  async function logIn(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      setToken(null);
      const res = await api.login(username, password);
      setToken(res.accessToken);
      setMe(await api.me());
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function allow() {
    if (!ask) return;
    setError(null);
    setBusy(true);
    try {
      const r = await connectApi.approve(ask);
      window.location.href = r.redirect;
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  }

  const name = app ?? "Your AI assistant";
  // The core checks this too; saying it here spares a child the Allow button that can't work
  const tooYoung = me?.role === "CHILD" && me.ageBand !== "TEEN_13_17";
  const claudeTeen = me?.role === "CHILD" && !tooYoung && /claude/i.test(name);

  return (
    <>
      <h1 style={{ marginBottom: 8 }}>Connect {name}</h1>
      <p className="lede">to Family Finance Coach</p>

      {problem && <p className="error" role="alert">{problem}</p>}

      {!problem && ask && app && !me && (
        <form className="panel" onSubmit={logIn}>
          <p style={{ marginTop: 0 }}>Log in with your own Family Finance Coach login. {name} never sees your password.</p>
          <label>
            Username
            <input value={username} onChange={(e) => setUsername(e.target.value)} autoCapitalize="none" autoComplete="username" required />
          </label>
          <label>
            Password
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
          </label>
          <button type="submit" disabled={busy}>{busy ? "Logging in…" : "Log in"}</button>
          {error && <p className="error" role="alert">{error}</p>}
          <p className="muted" style={{ marginBottom: 0 }}>Trying the demo? Log in as omar or sara (parents) with demo1234.</p>
        </form>
      )}

      {!problem && ask && app && me && (tooYoung || claudeTeen) && (
        <section className="panel" aria-label="Use the app">
          <p style={{ marginTop: 0 }}>
            {tooYoung
              ? <>Hi {me.displayName}! {name} is for people aged 13 and over, so keep using the Family Finance Coach app to ask for things and write down what you spent.</>
              : <>Hi {me.displayName}! Claude is for people aged 18 and over. Use the Family Finance Coach app, or ChatGPT with a parent&apos;s permission.</>}
          </p>
          <p><a className="btn" href="/child">Open the app</a></p>
          <button type="button" className="text" style={{ paddingLeft: 0, marginTop: 8 }}
            onClick={() => { setToken(null); setMe(null); }}>Use another login</button>
        </section>
      )}

      {!problem && ask && app && me && !tooYoung && !claudeTeen && (
        <section className="panel" aria-label="Allow">
          <p style={{ marginTop: 0 }}>
            <strong>{name}</strong> will act as <strong>{me.displayName}</strong> in {me.familyName}.
          </p>
          {me.role === "PARENT" ? (
            <ul>
              <li>See the family&apos;s money: budgets, bills, goals, the month summary and the children&apos;s requests.</li>
              <li>When you ask it to: record a payment or undo one, mark a bill paid, give pocket money, and say yes or no to a child&apos;s request.</li>
              <li>It can&apos;t change logins, passwords, rules or settings. Those stay in the app.</li>
            </ul>
          ) : (
            <ul>
              <li>See your wallet and your savings jar.</li>
              <li>When you ask it to: send a parent a request to buy something, or write down what you spent.</li>
              <li>It can never say yes to a request. A parent decides.</li>
            </ul>
          )}
          <p className="muted">
            What it reads goes to {name}&apos;s company under your own account with them. You can disconnect it any time
            in Family, Settings.
          </p>
          <div style={{ display: "flex", gap: 10, flexWrap: "wrap" }}>
            <button type="button" onClick={allow} disabled={busy}>{busy ? "Connecting…" : "Allow"}</button>
            <button type="button" className="quiet" disabled={busy} onClick={() => back(ask, { error: "access_denied" })}>Cancel</button>
          </div>
          {error && <p className="error" role="alert">{error}</p>}
          <button type="button" className="text" style={{ paddingLeft: 0, marginTop: 8 }}
            onClick={() => { setToken(null); setMe(null); }}>Not {me.displayName}? Use another login</button>
        </section>
      )}
    </>
  );
}
