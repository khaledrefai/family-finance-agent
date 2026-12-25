import type { Metadata } from "next";
import { AppMain } from "../shell";

export const metadata: Metadata = { title: "Tell us what you think · Family Finance Coach" };

export default function Layout({ children }: { children: React.ReactNode }) {
  return <AppMain>{children}</AppMain>;
}
