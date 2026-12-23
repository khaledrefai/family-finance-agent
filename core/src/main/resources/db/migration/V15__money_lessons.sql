-- The camel's money lessons for kids: which short lessons a child has finished. A lesson is finished the first time
-- its question is answered right, and that gives its stars once (in points_entry). The lessons themselves are fixed
-- text in the core (LessonCatalogue), so nothing here but the key.
CREATE TABLE lesson_done (
    family_id   UUID         NOT NULL REFERENCES family (id) ON DELETE CASCADE,
    member_id   UUID         NOT NULL REFERENCES member (id) ON DELETE CASCADE,
    lesson_key  VARCHAR(40)  NOT NULL,
    done_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (member_id, lesson_key)
);
CREATE INDEX lesson_done_family_idx ON lesson_done (family_id);
