"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { api, ApiError, Me, PLACE_EVENT, Role, setToken, SpendingRequest, uaeFeatures } from "@/lib/api";
import { stopLive, useLiveEvents } from "@/lib/live-stream";

// Shared by the parent and child pages: loads who I am and my visible requests,
// and sends me to /login if the token is missing or expired, or to my own screens if it is the wrong role.
// The requests reload by themselves when one is asked for, blocked or decided (the live stream, week 5).
export function useSession(expectedRole: Role) {
  const router = useRouter();
  const [me, setMe] = useState<Me | null>(null);
  const [requests, setRequests] = useState<SpendingRequest[]>([]);
  const [error, setError] = useState<string | null>(null);
  const loaded = useRef(false);
  const retry = useRef<ReturnType<typeof setTimeout> | null>(null);
  const tries = useRef(0);

  const reload = useCallback(async () => {
    if (retry.current) clearTimeout(retry.current);
    try {
      const who = await api.me();
      if (who.role !== expectedRole) {
        router.replace(who.role === "PARENT" ? "/parent" : "/child");
        return;
      }
      setMe(who);
      loaded.current = true;
      tries.current = 0;
      setRequests(await api.requests());
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) router.replace("/login");
      else if (!loaded.current && tries.current < 20) {
        // The screen can't show anything without me (often the server restarting after an update): try again
        // by itself, a little slower each time, instead of leaving the page on its loading placeholder.
        tries.current += 1;
        retry.current = setTimeout(() => reload(), Math.min(2000 * tries.current, 10000));
      } else setError((err as Error).message);
    }
  }, [expectedRole, router]);

  useEffect(() => {
    reload();
    return () => {
      if (retry.current) clearTimeout(retry.current);
    };
  }, [reload]);

  useLiveEvents(["hello", "REQUEST_WAITING", "REQUEST_BLOCKED", "REQUEST_DECIDED"], () => {
    reload();
  }, !!me);

  const logout = () => {
    stopLive();
    setToken(null);
    router.replace("/login");
  };

  return { me, requests, error, setError, reload, logout };
}

// True for UAE families paying in dirhams (price search, outings, dinners, gold price). Starts true, like the page
// the server prepared, then follows the family's setting from /api/me.
export function useUaeFeatures() {
  const [on, setOn] = useState(true);
  useEffect(() => {
    const follow = () => setOn(uaeFeatures());
    follow();
    api.me().catch(() => undefined); // refreshes the setting (and the currency) if it changed elsewhere
    window.addEventListener(PLACE_EVENT, follow);
    return () => window.removeEventListener(PLACE_EVENT, follow);
  }, []);
  return on;
}
