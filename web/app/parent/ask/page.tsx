"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { Loading } from "../../ui";

// Chat is the parents' home now (/parent). Old links and saved bookmarks to /parent/ask land there.
export default function OldChat() {
  const router = useRouter();
  useEffect(() => router.replace("/parent"), [router]);
  return <Loading />;
}
