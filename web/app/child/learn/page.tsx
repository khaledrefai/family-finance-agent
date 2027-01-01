"use client";

import Link from "next/link";
import { Suspense, useCallback, useEffect, useState } from "react";
import { useSearchParams } from "next/navigation";
import { Answer, Lesson, Lessons, lessonsApi, tryHref } from "@/lib/lessons";
import { Loading } from "../../ui";
import { useSession } from "../../use-session";
import { BuddySays, Camel, LessonArt, SmallStar } from "../kid-ui";

// Money school with the camel: seven short lessons about saving and spending. A lesson is a few small cards, read one
// at a time, then one question with big answer buttons. The core checks the answer: the first right answer finishes
// the lesson and gives its stars; a wrong one just says "try again", never a telling-off. Every lesson ends with a
// "Try it" step into the real app (Chat, or my goal), so the kid does what they just learned with their own money.
// Adam (6 to 9) gets bigger type. ?lesson=<key> opens one lesson straight away (Home's "Today's lesson").
function Learn() {
  const { me } = useSession("CHILD");
  const params = useSearchParams();
  const [data, setData] = useState<Lessons | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

  const load = useCallback(() => {
    lessonsApi.mine().then((d) => { setData(d); setFailed(false); }).catch(() => setFailed(true));
  }, []);
  useEffect(() => {
    if (me) load();
  }, [me, load]);
  useEffect(() => {
    const key = params.get("lesson");
    if (key) setOpen(key);
  }, [params]);

  if (!me) return <Loading />;
  const young = me.ageBand === "CHILD_6_9";
  if (failed) {
    return (
      <div className={`stack${young ? " young" : ""}`}>
        <header className="kid-head"><h1>Learn</h1></header>
        <p className="empty">The camel can&apos;t find the lessons right now. Try again soon.</p>
      </div>
    );
  }
  if (!data) return <Loading />;

  const lesson = open ? data.lessons.find((l) => l.key === open) : undefined;
  if (lesson) {
    const next = data.lessons.find((l) => !l.done && l.key !== lesson.key) ?? null;
    return (
      <div className={`stack${young ? " young" : ""}`}>
        <LessonView
          key={lesson.key}
          lesson={lesson}
          next={next}
          onAnswered={load}
          onClose={() => setOpen(null)}
          onNext={(k) => setOpen(k)}
        />
      </div>
    );
  }

  const allDone = data.done === data.total;
  return (
    <div className={`stack${young ? " young" : ""}`}>
      <header className="kid-head">
        <div style={{ flex: 1 }}>
          <h1>Learn</h1>
          <p className="muted">Money school with the camel</p>
        </div>
      </header>

      <section className="card learn-hero">
        <Camel size={young ? 96 : 84} />
        <div style={{ display: "grid", gap: 8 }}>
          <p className="card-title" style={{ margin: 0 }}>
            {allDone ? "You finished every lesson" : `${data.done} of ${data.total} lessons done`}
          </p>
          <div className="lesson-dots" role="img" aria-label={`${data.done} of ${data.total} lessons done`}>
            {data.lessons.map((l) => <span key={l.key} className={l.done ? "on" : undefined} />)}
          </div>
          <p className="muted" style={{ margin: 0 }}>
            {allDone ? "You can play any of them again." : "Each one takes about a minute. Answer the question to win stars."}
          </p>
        </div>
      </section>

      <ul className="lesson-list">
        {data.lessons.map((l) => (
          <li key={l.key}>
            <button type="button" className={`lesson-row${l.done ? " done" : ""}${l.key === data.nextKey ? " next" : ""}`} onClick={() => setOpen(l.key)}>
              <LessonArt art={l.art} size={young ? 60 : 52} />
              <span className="lesson-row-text">
                <span className="lesson-row-title">{l.title}</span>
                <span className="muted">{l.done ? "Done. Play again any time" : l.key === data.nextKey ? "Up next" : "A minute to learn"}</span>
              </span>
              <span className="earn">
                {l.done ? <span className="done-mark" aria-label="Done">✓</span> : <>+{l.stars} <SmallStar size={16} /></>}
              </span>
            </button>
          </li>
        ))}
      </ul>

      <BuddySays>
        <p>Stars are for learning and saving. They are not money, and nobody loses them.</p>
      </BuddySays>
    </div>
  );
}

/** One lesson: the cards one at a time, then the question, then the camel's answer and "Try it". */
function LessonView({ lesson, next, onAnswered, onClose, onNext }: {
  lesson: Lesson; next: Lesson | null; onAnswered: () => void; onClose: () => void; onNext: (key: string) => void;
}) {
  const [step, setStep] = useState(0);            // 0..cards-1 are the cards, cards.length is the question
  const [picked, setPicked] = useState<number | null>(null);
  const [result, setResult] = useState<Answer | null>(null);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const onQuestion = step >= lesson.cards.length;
  const href = tryHref(lesson.tryWhere);

  async function pick(i: number) {
    if (sending || result?.right) return;
    setPicked(i);
    setSending(true);
    setError(null);
    try {
      const a = await lessonsApi.answer(lesson.key, i);
      setResult(a);
      if (a.right) onAnswered();
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setSending(false);
    }
  }

  return (
    <>
      <header className="kid-head">
        <button type="button" className="text" onClick={onClose} aria-label="Back to all lessons">‹ Lessons</button>
      </header>
      <section className="card lesson-card" aria-live="polite">
        <div className="lesson-top">
          <LessonArt art={lesson.art} size={64} />
          <h1 style={{ fontSize: "1.6rem", margin: 0 }}>{lesson.title}</h1>
        </div>
        <div className="lesson-steps" role="img" aria-label={`Step ${Math.min(step + 1, lesson.cards.length + 1)} of ${lesson.cards.length + 1}`}>
          {[...lesson.cards, "?"].map((_, i) => <span key={i} className={i <= step ? "on" : undefined} />)}
        </div>

        {!onQuestion ? (
          <>
            <p className="lesson-text">{lesson.cards[step]}</p>
            <div style={{ display: "flex", gap: 8 }}>
              {step > 0 && <button type="button" className="quiet" onClick={() => setStep(step - 1)}>Back</button>}
              <button type="button" style={{ flex: 1 }} onClick={() => setStep(step + 1)}>
                {step === lesson.cards.length - 1 ? "Question time" : "Next"}
              </button>
            </div>
          </>
        ) : (
          <>
            <p className="lesson-text"><b>{lesson.question}</b></p>
            <div className="lesson-choices" role="group" aria-label="Answers">
              {lesson.choices.map((c, i) => {
                const state = result && picked === i ? (result.right ? " right" : " wrong") : "";
                return (
                  <button key={c} type="button" className={`quiet lesson-choice${state}`} onClick={() => pick(i)}
                          disabled={sending || !!result?.right} aria-pressed={picked === i}>
                    {c}
                  </button>
                );
              })}
            </div>
          </>
        )}
      </section>

      {error && <p className="error" role="alert">{error}</p>}

      {result && (
        <BuddySays>
          <p>{result.says}</p>
          {result.right && result.starsGiven > 0 && (
            <p className="star-win"><SmallStar size={22} /> +{result.starsGiven} stars for you</p>
          )}
          {!result.right && <button type="button" className="quiet" onClick={() => { setResult(null); setPicked(null); }}>Try again</button>}
        </BuddySays>
      )}

      {result?.right && (
        <section className="card try-it">
          <p className="label" style={{ margin: 0 }}>Try it</p>
          <p style={{ margin: 0 }}>{lesson.tryIt}</p>
          <div style={{ display: "flex", flexWrap: "wrap", gap: 8 }}>
            {href && <Link href={href} className="btn">Try it now</Link>}
            {next
              ? <button type="button" className="quiet" onClick={() => onNext(next.key)}>Next lesson: {next.title}</button>
              : <button type="button" className="quiet" onClick={onClose}>All lessons</button>}
          </div>
        </section>
      )}
    </>
  );
}

export default function LearnPage() {
  return (
    <Suspense fallback={<Loading />}>
      <Learn />
    </Suspense>
  );
}
