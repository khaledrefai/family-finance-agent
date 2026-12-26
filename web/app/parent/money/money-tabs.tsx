"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Masthead } from "../../ui";

// Header and the sections of the Money tab: where the money is and where it went (Overview), every line in and out
// (Statement), budgets, each account, and the month's plan (Month). Adding spending is on the + button, bills on the Spending tab.
const SECTIONS = [
  { href: "/parent/money", label: "Overview" },
  { href: "/parent/money/statement", label: "Statement" },
  { href: "/parent/money/budgets", label: "Budgets" },
  { href: "/parent/money/accounts", label: "Accounts" },
  { href: "/parent/money/month", label: "Month" },
];

export function MoneyHeader({ sub }: { sub: string }) {
  const path = usePathname();
  return (
    <>
      <Masthead title="Money" sub={sub} />
      <nav className="seg" aria-label="Money sections">
        {SECTIONS.map((s) => (
          <Link key={s.label} href={s.href} aria-current={s.href === path ? "page" : undefined}>
            {s.label}
          </Link>
        ))}
      </nav>
    </>
  );
}
