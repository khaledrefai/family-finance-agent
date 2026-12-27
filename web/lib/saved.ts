// "It's saved": one short message that pops up after any form saves, on every screen (parents, kids, setup).
// A form calls showSaved(...) once the core says yes; <SavedToast /> in the root layout shows it for a few seconds.
// It survives moving to another screen, so a form that goes back to a list after saving still says it worked.

export type SavedLink = { href: string; label: string };
export type SavedNote = { text: string; link?: SavedLink; at: number };

const EVENT = "ffc-saved";

export function showSaved(text: string, link?: SavedLink) {
  if (typeof window === "undefined" || !text) return;
  window.dispatchEvent(new CustomEvent<SavedNote>(EVENT, { detail: { text, link, at: Date.now() } }));
}

export function onSaved(listener: (n: SavedNote) => void): () => void {
  const handle = (e: Event) => listener((e as CustomEvent<SavedNote>).detail);
  window.addEventListener(EVENT, handle);
  return () => window.removeEventListener(EVENT, handle);
}

/** Shows the "Saved" message and hands the same words back, for a form that also keeps them under itself. */
export function savedNote(text: string, link?: SavedLink): string {
  showSaved(text, link);
  return text;
}
