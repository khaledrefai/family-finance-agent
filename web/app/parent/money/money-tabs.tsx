"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Back, Icon, Masthead } from "../../ui";

// Header of the Money tab and its sections. A row of five small headers didn't fit on a phone, so the Money overview
// shows the sections as four big tiles (two by two), and each section page has its own title with a way back to Money.
// Adding spending is on the + button, bills on the Spending tab.
const SECTIONS: { href: string; title: string; text: string; icon: Parameters<typeof Icon>[0]["name"] }[] = [
  { href: "/parent/money/statement", title: "Statement", text: "Every payment in and out", icon: "receipt" },
  { href: "/parent/money/budgets", title: "Budgets", text: "Spent so far against each", icon: "plan" },
  { href: "/parent/money/accounts", title: "Accounts", text: "Bank, cards and cash", icon: "card" },
  { href: "/parent/money/month", title: "Month's plan", text: "Where each month's money goes", icon: "calendar" },
];

export function MoneyHeader({ sub }: { sub: string }) {
  const path = usePathname();
  const section = SECTIONS.find((s) => path === s.href);
  if (section) {
    return (
      <>
        <Back href="/parent/money" label="Money" />
        <Masthead title={section.title} sub={sub} />
      </>
    );
  }
  return (
    <>
      <Masthead title="Money" sub={sub} />
      <nav className="money-tiles" aria-label="Money sections">
        {SECTIONS.map((s) => (
          <Link key={s.href} href={s.href}>
            <Icon name={s.icon} size={22} />
            <b>{s.title}</b>
            <span>{s.text}</span>
          </Link>
        ))}
      </nav>
    </>
  );
}
