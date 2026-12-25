package ae.familyfinance.core.lessons;

import ae.familyfinance.core.auth.CurrentMember;
import ae.familyfinance.core.common.ApiException;
import ae.familyfinance.core.lessons.LessonCatalogue.Lesson;
import ae.familyfinance.core.lessons.LessonCatalogue.TryIt;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The kids' money lessons: what a child has finished, checking an answer, and each kid's progress for the parents. */
@Service
public class LessonService {

    /** A lesson as a child sees it: no right answer in it, so the check stays here. */
    public record LessonView(String key, String title, String art, List<String> cards, String question,
                             List<String> choices, String tryIt, TryIt tryWhere, int stars, boolean done) {
    }

    public record Lessons(List<LessonView> lessons, int done, int total, String nextKey) {
    }

    public record Answer(boolean right, String says, int starsGiven, boolean done, int doneCount, int total) {
    }

    /** One child's progress, for a parent: how many lessons, and which ones. */
    public record KidLessons(UUID memberId, String name, int done, int total, List<String> finished) {
    }

    private final JdbcClient db;

    public LessonService(JdbcClient db) {
        this.db = db;
    }

    public Lessons forChild(CurrentMember me) {
        child(me);
        Set<String> done = done(me.memberId());
        List<LessonView> views = LessonCatalogue.LESSONS.stream()
                .map(l -> new LessonView(l.key(), l.title(), l.art(), l.cards(), l.question(), l.choices(), l.tryIt(),
                        l.tryWhere(), LessonCatalogue.STARS, done.contains(l.key())))
                .toList();
        String next = views.stream().filter(v -> !v.done()).map(LessonView::key).findFirst().orElse(null);
        return new Lessons(views, done.size(), views.size(), next);
    }

    /**
     * Checks a child's answer. The first right answer finishes the lesson and gives its stars; answering a finished
     * lesson again is fine (kids like to replay) but gives nothing more. A wrong answer is never counted against them.
     */
    @Transactional
    public Answer answer(CurrentMember me, String key, int choice) {
        child(me);
        Lesson l = LessonCatalogue.find(key)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "The camel doesn't have that lesson"));
        if (choice < 0 || choice >= l.choices().size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Pick one of the answers");
        }
        boolean right = choice == l.answer();
        int given = 0;
        if (right) {
            int added = db.sql("""
                    INSERT INTO lesson_done (family_id, member_id, lesson_key) VALUES (?, ?, ?)
                    ON CONFLICT (member_id, lesson_key) DO NOTHING
                    """).params(me.familyId(), me.memberId(), key).update();
            if (added == 1) {
                db.sql("INSERT INTO points_entry (family_id, member_id, points, reason) VALUES (?, ?, ?, ?)")
                        .params(me.familyId(), me.memberId(), LessonCatalogue.STARS, "Money lesson: " + l.title())
                        .update();
                given = LessonCatalogue.STARS;
            }
        }
        Set<String> done = done(me.memberId());
        return new Answer(right, right ? l.right() : l.wrong(), given, done.contains(key), done.size(),
                LessonCatalogue.LESSONS.size());
    }

    /** Each child in the family and the lessons they finished, in the catalogue's order. Parents only. */
    public List<KidLessons> forFamily(CurrentMember me) {
        if (!me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only a parent can see everyone's lessons");
        }
        record Kid(UUID id, String name) {
        }
        List<Kid> kids = db.sql("""
                SELECT id, display_name FROM member
                WHERE family_id = ? AND role = 'CHILD' AND active ORDER BY created_at, display_name
                """).param(me.familyId()).query((rs, n) -> new Kid(rs.getObject(1, UUID.class), rs.getString(2))).list();
        return kids.stream().map(k -> {
            Set<String> done = done(k.id());
            List<String> titles = LessonCatalogue.LESSONS.stream().filter(l -> done.contains(l.key()))
                    .map(Lesson::title).toList();
            return new KidLessons(k.id(), k.name(), titles.size(), LessonCatalogue.LESSONS.size(), titles);
        }).toList();
    }

    private Set<String> done(UUID member) {
        return new HashSet<>(db.sql("SELECT lesson_key FROM lesson_done WHERE member_id = ?").param(member)
                .query(String.class).list());
    }

    private static void child(CurrentMember me) {
        if (me.isParent()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The money lessons are for the kids");
        }
    }
}
