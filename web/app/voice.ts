"use client";

import { useCallback, useEffect, useRef, useState } from "react";

// Voice chat for Family Plus (khaled 2026-12-26). The browser's own speech service turns the parent's voice into words
// (Chrome uses Google's, Edge uses Microsoft's Azure, Safari uses Apple's) and reads answers aloud with its own voices. The app only ever
// gets the words, never a recording, and there is no new paid service or key. Firefox has no speech input: the mic
// button is then left out and typing works as before.

// The parts of the Web Speech API we use. TypeScript's DOM types don't include it (Chrome and Safari still prefix it).
interface SpeechResult { isFinal: boolean; 0: { transcript: string } }
interface SpeechEvent { resultIndex: number; results: ArrayLike<SpeechResult> }
interface Recognition {
  lang: string;
  interimResults: boolean;
  continuous: boolean;
  onresult: ((e: SpeechEvent) => void) | null;
  onerror: ((e: { error: string }) => void) | null;
  onend: (() => void) | null;
  start(): void;
  stop(): void;
  abort(): void;
}
type RecognitionCtor = new () => Recognition;

function recognitionCtor(): RecognitionCtor | null {
  if (typeof window === "undefined") return null;
  const w = window as unknown as { SpeechRecognition?: RecognitionCtor; webkitSpeechRecognition?: RecognitionCtor };
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null;
}

// The agents read English, so we listen for English, in the parent's own accent setting when it is an English one
function listenLang(): string {
  const l = typeof navigator === "undefined" ? "" : navigator.language;
  return /^en(-|$)/i.test(l) ? l : "en-GB";
}

const ERRORS: Record<string, string> = {
  "not-allowed": "The microphone is blocked. Allow it for this site in the browser settings, then try again.",
  "service-not-allowed": "The microphone is blocked. Allow it for this site in the browser settings, then try again.",
  "audio-capture": "No microphone was found on this device.",
  network: "Voice needs the internet to turn speech into words. Check the connection, or type instead.",
  "no-speech": "I didn't hear anything. Tap the mic and speak, or type instead.",
};

const SPEAK_KEY = "ffa.voice.speak";

/**
 * Listening: `start()` fills `heard` as the parent speaks and calls `onDone` with the words when they stop.
 * Speaking: `speak(text)` reads an answer aloud when `speakAnswers` is on (remembered on this device).
 */
export function useVoice(onDone: (words: string) => void) {
  const [canListen, setCanListen] = useState(false);
  const [canSpeak, setCanSpeak] = useState(false);
  const [listening, setListening] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const [heard, setHeard] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [speakAnswers, setSpeakAnswersState] = useState(true);
  const rec = useRef<Recognition | null>(null);
  const words = useRef("");
  const done = useRef(onDone);
  done.current = onDone;

  useEffect(() => {
    setCanListen(!!recognitionCtor());
    setCanSpeak(typeof window !== "undefined" && "speechSynthesis" in window);
    try {
      setSpeakAnswersState(localStorage.getItem(SPEAK_KEY) !== "off");
    } catch {
      /* private mode: keep the default */
    }
    return () => {
      rec.current?.abort();
      if (typeof window !== "undefined" && "speechSynthesis" in window) window.speechSynthesis.cancel();
    };
  }, []);

  const setSpeakAnswers = useCallback((on: boolean) => {
    setSpeakAnswersState(on);
    try {
      localStorage.setItem(SPEAK_KEY, on ? "on" : "off");
    } catch {
      /* not remembered, still works for this visit */
    }
    if (!on && "speechSynthesis" in window) window.speechSynthesis.cancel();
  }, []);

  const stopSpeaking = useCallback(() => {
    if ("speechSynthesis" in window) window.speechSynthesis.cancel();
    setSpeaking(false);
  }, []);

  const start = useCallback(() => {
    const Ctor = recognitionCtor();
    if (!Ctor || rec.current) return;
    stopSpeaking(); // don't let the app hear its own answer
    setError(null);
    setHeard("");
    words.current = "";
    const r = new Ctor();
    r.lang = listenLang();
    r.interimResults = true;
    r.continuous = false; // stops by itself when the parent pauses
    r.onresult = (e) => {
      let final = "";
      let interim = "";
      for (let i = 0; i < e.results.length; i++) {
        const res = e.results[i];
        if (res.isFinal) final += res[0].transcript;
        else interim += res[0].transcript;
      }
      words.current = final.trim();
      setHeard((final + interim).trim());
    };
    r.onerror = (e) => {
      if (e.error !== "aborted") setError(ERRORS[e.error] ?? "Voice didn't work this time. Try again, or type instead.");
    };
    r.onend = () => {
      rec.current = null;
      setListening(false);
      const said = words.current;
      if (said) done.current(said);
    };
    rec.current = r;
    try {
      r.start();
      setListening(true);
    } catch {
      rec.current = null;
      setError("Voice didn't start. Try again, or type instead.");
    }
  }, [stopSpeaking]);

  const stop = useCallback(() => rec.current?.stop(), []);

  const speak = useCallback((text: string) => {
    if (!speakAnswers || !("speechSynthesis" in window) || !text.trim()) return;
    const synth = window.speechSynthesis;
    synth.cancel();
    // "AED 400" reads better as "400 dirhams"; the screen keeps the written form
    const said = text.replace(/\bAED\s?(\d+(?:,\d{3})*(?:\.\d+)?)/g, "$1 dirhams").replace(/https?:\/\/\S+/g, "the link");
    const u = new SpeechSynthesisUtterance(said);
    u.lang = listenLang();
    u.onend = () => setSpeaking(false);
    u.onerror = () => setSpeaking(false);
    setSpeaking(true);
    synth.speak(u);
  }, [speakAnswers]);

  return { canListen, canSpeak, listening, speaking, heard, error, start, stop, speak, stopSpeaking, speakAnswers, setSpeakAnswers };
}
