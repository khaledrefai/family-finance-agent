"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { uaeFeatures } from "@/lib/api";
import { Icon } from "../ui";

// The round + button on every parent screen: one list of the things a parent comes to do, so no one has to know which
// tab an action lives in. Each line only opens the screen that already does the job; nothing is saved from here.
type Action = { href: string; icon: Parameters<typeof Icon>[0]["name"]; title: string; text: string; uae?: boolean };

const ACTIONS: Action[] = [
  { href: "/parent/money/add", icon: "pen", title: "Add spending", text: "Type a payment, or say it" },
  { href: "/parent/bills", icon: "receipt", title: "Pay a bill", text: "Pick a bill and mark it paid" },
  { href: "/parent/money/pocket", icon: "gift", title: "Give pocket money", text: "From your account into your child's wallet" },
  { href: "/parent/money/add?category=CHARITY", icon: "heart", title: "Give to charity", text: "Record a donation, zakat or sadaqah" },
  { href: "/parent/money/add?move=1", icon: "move", title: "Move money", text: "Bank to cash, between accounts, or pay a card" },
  { href: "/parent/bills#pay", icon: "salary", title: "Salary came in", text: "Put it in the account it landed in" },
  { href: "/parent/money#uploads", icon: "upload", title: "Upload a receipt or statement", text: "The app reads it for you" },
  { href: "/parent/money/statement", icon: "fix", title: "Fix a payment", text: "Open the statement and tap the line" },
  { href: "/parent/money/compare", icon: "tag", title: "Compare prices", text: "Find the best total before you buy", uae: true },
];

// Screens where the button would cover the form the parent is filling in, or where it has nothing to add.
// Chat (the home, /parent) has its own + beside the message box instead, so nothing floats over the chat.
const HIDDEN = ["/parent/ask", "/parent/money/add", "/parent/money/pocket"];
const HIDDEN_EXACT = ["/parent"];

export function ActionButton() {
  const path = usePathname() ?? "";
  const [open, setOpen] = useState(false);
  const hidden = HIDDEN_EXACT.includes(path) || HIDDEN.some((p) => path.startsWith(p));

  // Room under the page for the button, so it never covers the last line
  useEffect(() => {
    if (hidden) return;
    const main = document.querySelector("main");
    main?.classList.add("with-fab");
    return () => main?.classList.remove("with-fab");
  }, [hidden]);

  useEffect(() => setOpen(false), [path]);

  if (hidden) return null;

  return (
    <>
      <button type="button" className="fab" aria-label="What do you want to do?" aria-haspopup="dialog" onClick={() => setOpen(true)}>
        <Icon name="plus" size={28} />
      </button>
      {open && <ActionSheet onClose={() => setOpen(false)} />}
    </>
  );
}

// The list of every action, as a sheet from the bottom. The floating + opens it, and so does the + beside Chat's box.
export function ActionSheet({ onClose }: { onClose: () => void }) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);
  const list = ACTIONS.filter((a) => !a.uae || uaeFeatures());
  return (
    <div className="sheet-backdrop" onClick={onClose}>
      <section className="sheet" role="dialog" aria-modal="true" aria-label="What do you want to do?" onClick={(e) => e.stopPropagation()}>
        <span className="grip" aria-hidden="true" />
        <div className="sheet-head">
          <h2>What do you want to do?</h2>
          <button type="button" className="close" aria-label="Close" onClick={onClose} autoFocus>×</button>
        </div>
        <nav className="action-list" aria-label="Actions">
          {list.map((a) => (
            <Link key={a.href} href={a.href} onClick={onClose}>
              <span className="action-icon"><Icon name={a.icon} /></span>
              <span><b>{a.title}</b><small>{a.text}</small></span>
            </Link>
          ))}
        </nav>
      </section>
    </div>
  );
}
