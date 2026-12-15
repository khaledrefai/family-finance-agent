-- User feedback and the short "would you pay?" interview, for the pitch deck's validation slide.
-- app_feedback: a quick rating with an optional comment, from anyone in a family (parents 1-5; a kid's three faces are
-- stored as 1, 3 and 5). Can be given many times. parent_interview: seven questions, one answer set per parent (saving
-- again replaces it). The seeded demo family can answer too (judges try the app), but the results always leave it out.
CREATE TABLE app_feedback (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id   UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id   UUID         NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    role        VARCHAR(16)  NOT NULL CHECK (role IN ('PARENT', 'CHILD')),
    rating      SMALLINT     NOT NULL CHECK (rating BETWEEN 1 AND 5),
    liked       VARCHAR(30),                 -- the part of the app they like most, from a fixed list (optional)
    comment     VARCHAR(1000),
    screen      VARCHAR(60),                 -- where it was given, e.g. /parent/family
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX app_feedback_created_idx ON app_feedback (created_at DESC);
CREATE INDEX app_feedback_member_idx ON app_feedback (member_id, created_at DESC);

CREATE TABLE parent_interview (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    family_id         UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id         UUID         NOT NULL UNIQUE REFERENCES member (id) ON DELETE CASCADE,
    track_today       VARCHAR(20)  NOT NULL CHECK (track_today IN
                          ('BANK_APP', 'SPREADSHEET', 'OTHER_APP', 'NOTEBOOK', 'IN_MY_HEAD', 'NOT_REALLY')),
    hardest_part      VARCHAR(500),
    most_useful       VARCHAR(20)  NOT NULL CHECK (most_useful IN
                          ('KIDS_ASK', 'FREE_UNTIL_PAYDAY', 'RECEIPTS', 'PRICE_COMPARE', 'DINNERS', 'SUMMARY',
                           'GOALS', 'NOTHING_YET')),
    would_pay         VARCHAR(5)   NOT NULL CHECK (would_pay IN ('YES', 'MAYBE', 'NO')),
    max_monthly_aed   SMALLINT     NOT NULL CHECK (max_monthly_aed IN (0, 9, 19, 29, 49)),  -- 49 = 49 or more
    worth_paying_for  VARCHAR(500),
    recommend         SMALLINT     NOT NULL CHECK (recommend BETWEEN 0 AND 10),
    follow_up_ok      BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
