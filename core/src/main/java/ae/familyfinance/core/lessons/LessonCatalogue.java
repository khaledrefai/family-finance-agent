package ae.familyfinance.core.lessons;

import java.util.List;
import java.util.Optional;

/**
 * The camel's money lessons for kids: seven short, fixed lessons about saving and spending. Each has a few small cards to
 * read, one question with two or three answers, and a "try it" step that sends the kid to the part of the app where
 * they can do what the lesson says. Written by people, not an agent, so a child always reads the same, checked words.
 * The numbers in the questions are part of the lesson text, never the family's money.
 */
public final class LessonCatalogue {

    /** Stars for finishing a lesson, given once: the first time its question is answered right. */
    public static final int STARS = 2;

    /** Where "Try it" goes in the kid app: Ask (what I bought, what I want), my goal on Home, my silver jar, or nowhere. */
    public enum TryIt { BOUGHT, WANT, GOAL, SILVER, NONE }

    public record Lesson(String key, String title, String art, List<String> cards, String question,
                         List<String> choices, int answer, String right, String wrong, String tryIt, TryIt tryWhere) {
    }

    public static final List<Lesson> LESSONS = List.of(
            new Lesson("needs-wants", "Needs and wants", "scale",
                    List.of("A need is something you must have, like food, water and things for school.",
                            "A want is nice to have, like a game, a toy or new headphones.",
                            "Wants are fine. The trick is to pick them on purpose, after the needs."),
                    "Which one is a need?",
                    List.of("A water bottle for school", "A new skin in a game"), 0,
                    "Yes. You need water every day. The game skin is a want, and that is fine too.",
                    "Not quite. A game skin is fun, but you can live without it. Try again.",
                    "Next time you ask for something, think: is it a need or a want?", TryIt.WANT),
            new Lesson("save-first", "Save first, then spend", "jar",
                    List.of("When pocket money comes, put a little in your goal jar first.",
                            "Then you can spend what is left without worrying.",
                            "A little every week grows into something big."),
                    "Your pocket money arrives. What do you do first?",
                    List.of("Put some in my goal jar", "Spend it all at the canteen", "Leave it and forget it"), 0,
                    "That's it. Saving first means your goal always moves forward.",
                    "Hmm, then your goal never grows. Try again.",
                    "Look at your goal jar on Home and see how far it has got.", TryIt.GOAL),
            new Lesson("wait-a-day", "Wait a day", "clock",
                    List.of("Seen something you want right now? Wait one day.",
                            "If you still want it tomorrow, it is a real want. Then ask.",
                            "Lots of must-have feelings go away by the morning."),
                    "You see a toy you love in the shop. What is a smart first step?",
                    List.of("Wait a day and think about it", "Buy it straight away"), 0,
                    "Good thinking. If you still love it tomorrow, you can ask for it.",
                    "Buying straight away is how money disappears. Try again.",
                    "Found something you want? Search it in Chat, then wait a day before you send it.", TryIt.WANT),
            new Lesson("compare-prices", "Same thing, different prices", "tag",
                    List.of("The same headphones can cost more in one shop than in another.",
                            "Delivery is part of the price too, so look at the total.",
                            "In Chat, the camel checks the shops and shows the total for you."),
                    "Shop A: 120 dirhams plus 10 for delivery. Shop B: 125 dirhams with free delivery. Which costs less?",
                    List.of("Shop A", "Shop B"), 1,
                    "Right. Shop A is 130 dirhams in total, so Shop B is cheaper.",
                    "Look again: add the delivery to Shop A. Try again.",
                    "Search something you want in Chat and see which shop has the best total.", TryIt.WANT),
            new Lesson("small-spends", "Small spends add up", "coins",
                    List.of("A 5-dirham juice does not feel like much.",
                            "Every school day, it is about 100 dirhams a month.",
                            "Telling the camel what you buy shows you where your money really goes."),
                    "What helps you see where your money goes?",
                    List.of("Telling the camel what I bought", "Guessing at the end of the month"), 0,
                    "Yes. And every time you tell the camel, you get a star.",
                    "Guessing is easy to get wrong. Try again.",
                    "Tell the camel what you bought today.", TryIt.BOUGHT),
            new Lesson("giving", "Save, spend and share", "heart",
                    List.of("Saving is for later. Spending is for now.",
                            "Sharing is for other people, like giving a little in Ramadan.",
                            "Many families keep a small part of their money for giving."),
                    "Saving is for later, and spending is for now. What is sharing for?",
                    List.of("Helping other people", "Nothing really"), 0,
                    "That's right. Even a small gift can help someone a lot.",
                    "Sharing does a lot of good. Try again.",
                    "Talk with your parents about a way your family can share.", TryIt.NONE),
            // khaled 2026-12-31: encourage kids to save by buying a silver ounce. About the saving habit and patience;
            // it never says silver goes up, or that it is a way to get rich.
            new Lesson("silver", "Saving for a silver coin", "coin",
                    List.of("Silver is a shiny metal. A 1-ounce silver coin weighs about 31 grams.",
                            "You can save for one, a little each week, in your silver jar. When it is full, a parent buys the coin for you.",
                            "The price of silver changes every day. It can go up, and it can go down."),
                    "This week the silver price went down a little. What does that mean for your coin?",
                    List.of("It is worth a bit less today, and the price can change again", "My coin has gone away",
                            "Silver always goes up, so it doesn't matter"), 0,
                    "Yes. Your coin is still yours. Its price moves up and down, and you keep it for the long run.",
                    "Not quite. The coin stays yours, but its price can go up or down. Try again.",
                    "Open your silver jar and put a little in.", TryIt.SILVER));

    private LessonCatalogue() {
    }

    public static Optional<Lesson> find(String key) {
        return LESSONS.stream().filter(l -> l.key().equals(key)).findFirst();
    }
}
