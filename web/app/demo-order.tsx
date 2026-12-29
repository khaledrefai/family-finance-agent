"use client";

import { dayLongMonth } from "@/lib/live";
import type { DemoOrder } from "@/lib/shopping";

// The card a demo order shows once placed: what was ordered where, the total, when it would arrive, and Cancel.
// It always says plainly that no real order was sent and no money moved.
export function DemoOrderCard({ order, onCancel, busy }: { order: DemoOrder; onCancel?: () => void; busy?: boolean }) {
  const cancelled = order.status === "CANCELLED";
  return (
    <section className="card demo-order" style={{ display: "grid", gap: 6 }} aria-live="polite">
      <div className="row" style={{ padding: 0 }}>
        <span className="card-title">{cancelled ? "Demo order cancelled" : "Demo order placed"}</span>
        <span className="stamp-mini demo">Demo</span>
      </div>
      <span className="muted" style={{ fontSize: 13 }}>{order.ref} · {order.store}{cancelled ? "" : ` · arrives by ${dayLongMonth(order.arrivesOn)}`}</span>
      <div className="rows">
        {order.items.map((i, n) => (
          <div key={n} className="row shop-line">
            <span style={{ display: "grid", gap: 2 }}>
              <span>{i.packs > 1 ? `${i.packs} × ` : ""}{i.name}</span>
              <span className="muted" style={{ fontSize: 13 }}>{i.store}: {i.title}</span>
            </span>
            <b>{i.cost.text}</b>
          </div>
        ))}
        <div className="row"><span><b>Total</b>{order.paidFrom ? <span className="muted"> · paid from {order.paidFrom}</span> : null}</span><b>{order.total.text}</b></div>
      </div>
      {order.left.length > 0 && <span className="muted" style={{ fontSize: 13 }}>Not in this order (no shop had them): {order.left.join(", ")}.</span>}
      {order.warning && <span className="muted" style={{ fontSize: 13 }}>{order.warning}</span>}
      <span className="trust">{order.note}</span>
      {!cancelled && onCancel && (
        <button type="button" className="quiet" style={{ justifySelf: "start" }} disabled={busy} onClick={onCancel}>Cancel the order</button>
      )}
    </section>
  );
}
