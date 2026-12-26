-- Which plan a family is on (2026-12-26). FREE is the full core loop; PLUS is Family Plus (about AED 19 a month,
-- decided 2026-10-24). There is no payment step yet: the app owner moves a family with ./deploy.sh plan.
-- Family Plus brings voice chat first. The demo family always counts as Family Plus (see Family.isPlus).
ALTER TABLE family ADD COLUMN plan VARCHAR(8) NOT NULL DEFAULT 'FREE' CHECK (plan IN ('FREE', 'PLUS'));
