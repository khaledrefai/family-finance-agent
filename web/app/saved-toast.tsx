"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { onSaved, SavedNote } from "@/lib/saved";
import { Icon } from "./ui";

/** The green "Saved" message that pops up after a form saves. Stays 6 seconds (longer with a link), or until closed. */
export function SavedToast() {
  const [note, setNote] = useState<SavedNote | null>(null);
  useEffect(() => onSaved(setNote), []);
  useEffect(() => {
    if (!note) return;
    const t = setTimeout(() => setNote(null), note.link ? 9000 : 6000);
    return () => clearTimeout(t);
  }, [note]);
  if (!note) return null;
  return (
    <div className="toast saved-toast" role="status" aria-live="polite" key={note.at}>
      <span className="saved-tick" aria-hidden="true"><Icon name="check" size={18} /></span>
      <span style={{ flex: 1, fontSize: 14, lineHeight: 1.4 }}>
        {note.text}
        {note.link && <> <Link href={note.link.href} onClick={() => setNote(null)} className="saved-link">{note.link.label}</Link></>}
      </span>
      <button type="button" className="text" aria-label="Close" onClick={() => setNote(null)}>×</button>
    </div>
  );
}
