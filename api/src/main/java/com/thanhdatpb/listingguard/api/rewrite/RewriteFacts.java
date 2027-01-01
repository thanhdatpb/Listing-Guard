package com.thanhdatpb.listingguard.api.rewrite;

import static java.util.Map.entry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The facts a rewrite may not change. A proposal may move and remove words; it may not state or deny a number, or a word about
 * material, origin, certification, safety, personalization, affiliation, size or quantity, that no text of the listing states or
 * denies the same way; it may not drop what limits a material ("faux", "plated", "blend"), promise "X safe" or "X proof" where
 * no sentence says so of X, say "hand painted" or "made in X" where no sentence does, count something else with a number of the
 * listing, or state what the listing only denies or what the text it replaces denies. Bounded English lists and a simple reading
 * of negations: a floor, not proof that a proposal is true, which is why the preview also names every word the listing did not
 * have. No pattern recurses or backtracks without bound: a seller's description is untrusted and can be large.
 */
public final class RewriteFacts {

    private static final String NEGATION = "it removes a negation";
    private static final String NUMBER = "it adds a number the listing does not state";
    private static final String CLAIM = "it adds a material, origin, certification, safety, personalization, affiliation or "
            + "quantity claim the listing does not state";

    // possessive: a repeated group that can give text back recurses once per repeat, and "1,1,1,..." overflowed the stack
    private static final Pattern TOKEN = Pattern.compile("\\p{N}++(?:[.,]\\p{N}++)*+|\\p{L}++(?:['’]\\p{L}++)*+");
    /** Where a sentence ends: punctuation that is not inside a number, a spaced hyphen, or "but". */
    private static final Pattern SENTENCE = Pattern.compile(
            "(?<!\\p{N})\\.|\\.(?!\\p{N})|[;:!?()\\[\\]|•·–—\\n]|\\s-\\s|\\bbut\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMA = Pattern.compile("(?<!\\p{N}),|,(?!\\p{N})");
    /** A tag of HTML that ends a line. Any other tag sits inside one, and what its attributes hold states nothing. */
    private static final Pattern LINE_TAG = Pattern.compile(
            "</?(?:p|br|li|ul|ol|div|table|tr|td|th|h[1-6]|hr|blockquote|section|article|pre)\\b[^<>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("</?\\p{L}[^<>]*>");
    /** An apostrophe written as HTML, so that "isn&#39;t" stays one word. */
    private static final Pattern APOSTROPHE = Pattern.compile("&(?:#39|#x27|#8217|#x2019|rsquo|lsquo|apos);",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern US = Pattern.compile("(?<!\\p{L})u\\.\\s?s\\.(?:\\s?a\\.)?", Pattern.CASE_INSENSITIVE);
    /** "B.P.A." is one word, not one a letter. */
    private static final Pattern DOTTED = Pattern.compile("(?<![\\p{L}\\p{N}])(?:\\p{L}\\.){2,}+");
    private static final Pattern MADE_IN_US = Pattern.compile(
            "\\b(made|manufactured|printed|assembled|produced|designed) in (?:the )?us\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern US_MADE = Pattern.compile("\\bus[ -]made\\b", Pattern.CASE_INSENSITIVE);
    /** The "No." of "No. 1" ends no sentence; after a question or a colon it is the answer. */
    private static final Pattern NUMBER_SIGN = Pattern.compile("(?<![:?]\\s{0,3})\\bno\\.(?=\\s*\\p{N})", Pattern.CASE_INSENSITIVE);
    /** "Q:" and "A:" label a line; they are not words of it. */
    private static final Pattern LABEL = Pattern.compile("(?<![\\p{L}\\p{N}])(?:q|a|answer)\\s*:", Pattern.CASE_INSENSITIVE);
    /** A mark that says no in a list of care instructions; "5 ✖ 7" is a size. */
    private static final Pattern NO_MARK = Pattern.compile("[❌✗✘🚫⛔]|✖(?!\\s?\\p{N})");
    /** 12" is 12 inch; four digits are a year, not a length. */
    private static final Pattern INCHES = Pattern.compile("(?<!\\p{N})(\\p{N}{1,3})\\s?[\"″](?![\\p{L}\\p{N}])");
    /** "1,000" is 1000. */
    private static final Pattern THOUSANDS = Pattern.compile("(?<=\\p{N}),(?=\\p{N}{3}(?!\\p{N}))");
    private static final Pattern BY_HAND = Pattern.compile(
            "\\b(made|painted|knit|knitted|stitched|woven|carved|sewn|crafted|dyed|printed|drawn|lettered|crocheted|embroidered)"
            + " by hand\\b", Pattern.CASE_INSENSITIVE);
    /** "Color: Gold" names a color, not a metal. */
    private static final Pattern COLOR = Pattern.compile("\\bcolou?rs?\\s*:\\s*", Pattern.CASE_INSENSITIVE);
    /** The aside of "not, however, waterproof". */
    private static final Pattern ASIDE = Pattern.compile(",\\s*(?:however|though|unfortunately|sadly)\\s*,", Pattern.CASE_INSENSITIVE);
    /** "do not use in: the oven", and a line broken right after a negation, read on. */
    private static final Pattern RUNS_ON = Pattern.compile(
            "\\b(in|for|on|to|with|use)\\s*:|\\b(not|never|no|cannot|without|avoid)[ \\t]*\\n|(n['’]t)[ \\t]*\\n",
            Pattern.CASE_INSENSITIVE);
    private static final String BULLETS = "-•*–·●▪";
    /** One spelling for "waterproof" and "water proof", "handmade" and "hand made". */
    private static final Pattern JOINED = Pattern.compile("(.{3,}?)(safe|free|proof|friendly|made)");
    private static final Map<String, String> SAME = Map.ofEntries(entry("wooden", "wood"), entry("lbs", "lb"),
            entry("colour", "color"), entry("colored", "color"), entry("coloured", "color"), entry("grey", "gray"),
            entry("printed", "print"), entry("painted", "paint"), entry("textured", "texture"), entry("toned", "tone"),
            entry("plating", "plated"), entry("ounce", "oz"), entry("pcs", "piece"), entry("knitted", "knit"),
            entry("crocheted", "crochet"), entry("embroidered", "embroidery"), entry("embroider", "embroidery"),
            entry("engraved", "engrave"), entry("engraving", "engrave"), entry("customizable", "custom"),
            entry("customisable", "custom"), entry("customize", "custom"), entry("customise", "custom"),
            entry("customized", "custom"), entry("customised", "custom"));

    // price and quantity are the numbers of the offer, images are addresses, who_made and when_made are codes: none states anything
    private static final Set<String> NOT_TEXT = Set.of("price", "quantity", "images", "who_made", "when_made");
    private static final Set<String> NEGATIONS = Set.of("no", "not", "non", "without", "never", "cannot", "nor", "neither", "avoid",
            "unsuitable", "incompatible", "isnt", "arent", "wasnt", "werent", "doesnt", "dont", "didnt", "cant", "wont", "shouldnt",
            "wouldnt", "couldnt", "hasnt", "havent");
    /** A negation and the word after it that deny nothing of the product. */
    private static final Set<String> IDIOMS = Set.of("not only", "not just", "not today", "no bad", "no brainer", "dont miss",
            "don't miss", "don’t miss", "dont wait", "don't wait", "don’t wait", "not hesitate", "dont hesitate",
            "don't hesitate", "don’t hesitate", "isnt just", "isn't just", "isn’t just", "not forget", "dont forget", "don't forget",
            "don’t forget", "not worry", "dont worry", "don't worry", "don’t worry", "cant wait", "can't wait", "can’t wait",
            "cannot wait");
    /** "no show socks", "no soliciting sign": what a product is called, so only the next word is denied. */
    private static final Set<String> NAMED_WITH_NO = stems("show tie pull slip iron sew mess snag chip fade spill peek crease run "
            + "drill bake dig soliciting smoking parking trespassing assembly nail place");
    /** "do not disturb", "batteries not included": only the next word is denied. */
    private static final Set<String> ONE_AFTER_NOT = Set.of("disturb", "included", "required", "needed");
    /** A clause made of these, with a no among them, answers the one before it: "Dishwasher safe: no.", "No, it isn't". */
    private static final Set<String> ANSWERS = stems("no not nope never really recommended advised suitable quite sorry at all "
            + "unfortunately sadly absolutely definitely yet currently possible it is its isnt isn't isn’t we dont don't don’t do "
            + "does doesnt doesn't doesn’t recommend this safe proof resistant friendly");
    /** Words between a negation and what it denies: "not a toy", "not for outdoor use". */
    private static final Set<String> FILLERS = Set.of("a", "an", "the", "for", "in", "on", "to", "with", "of", "from", "at", "as",
            "by");
    /** And words that only link it: "not suitable for children", "not recommended for sensitive skin". */
    private static final Set<String> LINKING = stems("suitable recommended compatible intended designed meant safe use used fit "
            + "more longer need");
    private static final Set<String> USES = Set.of("use", "using");
    /** "lead free shipping" offers free shipping; it says nothing of lead. */
    private static final Set<String> OFFERS = stems("shipping delivery returns");
    /** After "X free" these are a present, unless X is something a product is promised to be without. */
    private static final Set<String> PRESENTS = stems("gift wrap wrapping sample");
    /** Words that "free" or "safe" does not speak of: "feel free", "totally safe". */
    private static final Set<String> NO_SUBJECT = stems("a all also always an and are as at be buy by completely extra feel for "
            + "from fully get got i in is it its just now of on one or plus so super the three to totally two very we with you your");
    private static final Set<String> PROMISES = Set.of("safe", "proof", "resistant", "friendly");
    private static final Set<String> AGAINST = Set.of("against", "for", "from", "in", "on", "to", "with");
    private static final Set<String> JOINS = Set.of("and", "or", "nor");
    /** What "hand" says of how a thing is made. */
    private static final Set<String> CRAFTS = stems("made paint knit stitched woven carved sewn crafted dyed blown stamped print "
            + "lettered drawn engrave poured tooled crochet embroidery");
    /** Before these "made" is a verb ("made for dad"); before anything else "X made" says who or where. */
    private static final Set<String> PREPOSITIONS = Set.of("in", "to", "with", "of", "for", "from", "by", "at", "on", "into", "using");
    /** Two words that claim something together and nothing apart, spelled as {@link #one} spells them. */
    private static final Set<String> PAIRS = Stream.of("plus size", "fair trade", "quick dry")
            .map(pair -> Stream.of(pair.split(" ")).map(RewriteFacts::one).collect(Collectors.joining(" ")))
            .collect(Collectors.toUnmodifiableSet());
    /** A list can end in one of these for all its items: "dishwasher, microwave and oven safe". */
    private static final Set<String> SHARED = Set.of("safe", "free", "proof");
    /** Skipped to find what a number counts: "11 or 15 oz", "11 x 14 inch". */
    private static final Set<String> LISTED = Set.of("or", "and", "x", "to");
    /** What "X free" is usually a promise of. */
    private static final Set<String> ABSENCES = stems("lead bpa gluten sugar cruelty latex nut peanut toxin phthalate paraben "
            + "fragrance scent dye dairy lactose egg wheat soy gmo alcohol oil animal plastic silicone nickel cadmium mercury "
            + "aluminum aluminium formaldehyde sulfate sulphate pfas chemical preservative additive allergen caffeine tobacco");
    private static final Set<String> MATERIALS = stems("cotton polyester ceramic porcelain stoneware earthenware glass crystal wood "
            + "bamboo oak walnut maple pine metal steel stainless aluminum aluminium brass copper bronze gold silver sterling "
            + "platinum titanium tungsten leather suede silk satin velvet wool cashmere linen hemp canvas denim nylon spandex "
            + "acrylic plastic silicone rubber resin vinyl latex clay marble granite stone pearl diamond ivory fur feather paper "
            + "fleece sherpa moissanite sapphire ruby emerald cork terracotta felt beeswax soy");
    private static final Set<String> METALS = stems("gold silver bronze copper brass platinum");
    /** What says a material is not the thing itself, when it stands before it ... */
    private static final Set<String> FAKES = stems("faux fake imitation synthetic artificial simulated mock pu vegan");
    /** ... or right before it ... */
    private static final Set<String> BEFORE = stems("faux fake imitation synthetic artificial simulated mock pu vegan eco grown "
            + "created bonded rose like engineered glass shell pvc mdf");
    /** ... or right after it: "gold plated", "wood effect", "cotton blend". */
    private static final Set<String> AFTER = stems("plated plating tone effect look style finish filled coated color print foil "
            + "accent trim grain paint veneer screen design pattern texture like inspired feel blend vermeil dipped electroplated "
            + "overlay leaf over");
    /** These limit only some materials: a "canvas print" is canvas, a "leather print" is not leather. */
    private static final Map<String, Set<String>> ONLY = Map.of("print", stems("leather wood marble stone granite fur velvet denim"),
            "screen", stems("silk"), "rose", stems("gold"), "eco", stems("leather"), "glass", stems("pearl"), "shell",
            stems("pearl"), "pvc", stems("leather"), "mdf", stems("wood"), "leaf", METALS, "over", METALS);
    /** "dipped in 24k gold", "plated with silver". */
    private static final Set<String> COATS = stems("plated dipped coated filled electroplated");
    private static final Set<String> KARAT = Set.of("k", "kt", "karat", "carat");
    private static final Set<String> CLAIMS = Stream.concat(MATERIALS.stream(), stems(
            // origin and nature
            "golden solid organic natural vegan recycled sustainable eco handcrafted handwoven handpainted hand artisan vintage "
            + "antique original authentic genuine real pure made usa american america italian italy japanese japan french france "
            + "german germany british uk china chinese korea korean indian india vietnam vietnamese mexican mexico canada canadian "
            + "egyptian swiss switzerland turkey turkish portugal portuguese spain spanish thailand thai pakistan pakistani "
            + "bangladesh taiwan europe european africa african peru peruvian brazil brazilian ireland irish scotland scottish "
            + "england english australia australian local eu nepal indonesia cambodia philippines morocco poland "
            // certification, safety and performance
            + "certified certification certificate certify approved kosher halal clinically proven dermatologist fda ce ul gots oeko "
            + "fsc iso astm ukca gia igi tested compliant compliance safe safety toxic bpa lead hypoallergenic antibacterial "
            + "antimicrobial anti sterile medical therapeutic cure heals healing health water proof resistant friendly fire flame "
            + "shatter weather leak flammable durable breathable stretch stretchable dishwasher microwave food child children baby "
            + "kids uv washable insulated guarantee guaranteed warranty biodegradable compostable recyclable rechargeable unscented "
            + "essential "
            // personalization, decoration and affiliation
            + "personalized personalize personalization personalizable custom engrave engravable monogram monogrammed embroidery "
            + "sublimated sublimation etched stitched knit crochet woven quilted dyed paint carved forged blown name photo initials "
            + "bespoke official officially licensed authorized collaboration collab inspired replica compatible "
            // rights and law: only the seller can know them, and no check here proves them (AI-QA03)
            + "trademark trademarked copyright copyrighted patent patented registered legal legally lawful infringement infringing "
            // size, quantity and scarcity
            + "set pack pair bundle piece dozen double triple trio duo kit one two three four five six seven eight nine ten eleven "
            + "twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty "
            + "ninety hundred thousand xs xl xxl xxxl xxxxl king queen jumbo large small medium mini oversized oz ml liter inch "
            + "cm mm lb kg gram limited exclusive edition rare free").stream()).collect(Collectors.toUnmodifiableSet());

    private RewriteFacts() {
    }

    /**
     * One word of a text: whether the text denies it, whether it is the first word of the denial, whether it is only read as
     * denied ("flour" in "no gluten flour"), and what limits it.
     */
    private record Word(String stem, boolean denied, boolean first, boolean loose, Set<String> limits) {
        Word deny(boolean isFirst) {
            return new Word(stem, true, isFirst, false, limits);
        }
    }

    /** A stated number: what stands before and after it, and what comes before "of" it. */
    private record Count(String number, String before, String after, String of) {
    }

    /** What one or more texts state and deny, as far as the lists of this class read them. */
    static final class Facts {
        private final List<Word> words = new ArrayList<>();
        private final Set<String> stated = new HashSet<>();
        private final Set<String> denied = new HashSet<>();
        /** The denied words a proposal may not state at all. */
        private final Set<String> forbidden = new HashSet<>();
        /** For each stated material, what limits it each time; empty when nothing does. */
        private final Map<String, Set<Set<String>>> materials = new HashMap<>();
        /** "dishwasher safe" or "hand paint", read leniently: what these texts can be held to say. */
        private final Set<String> holds = new HashSet<>();
        /** The same, read strictly: what these texts ask a listing to have said. */
        private final Set<String> asks = new HashSet<>();
        private final List<Count> counts = new ArrayList<>();
        /** What a number counts: the word after it, or the word before "of" it. */
        private final Map<String, Set<String>> counted = new HashMap<>();
        /** Every neighbor of a number, "*" when it stands alone. */
        private final Map<String, Set<String>> beside = new HashMap<>();

        private void read(String text) {
            List<List<Word>> read = new ArrayList<>();
            for (List<String> clause : clauses(prepared(text))) {
                if (!read.isEmpty() && answersNo(clause)) {
                    List<Word> before = read.getLast();
                    for (int i = 0; i < before.size(); i++) {
                        before.set(i, before.get(i).deny(i == 0));
                    }
                }
                read.add(clause(clause));
            }
            List<Word> all = new ArrayList<>();
            for (List<Word> clause : read) {
                all.addAll(clause);
                for (int i = 0; i < clause.size(); i++) {
                    Word word = clause.get(i);
                    (word.denied() ? denied : stated).add(word.stem());
                    if (word.denied()) {
                        if (!word.loose()) {
                            forbidden.add(word.stem());
                        }
                        continue;
                    }
                    if (MATERIALS.contains(word.stem())) {
                        materials.computeIfAbsent(word.stem(), key -> new HashSet<>()).add(word.limits());
                    }
                    if (PROMISES.contains(word.stem())) {
                        promise(clause, i);
                    }
                    phrase(clause, i);
                }
            }
            count(all);
            words.addAll(all);
        }

        /** What the "safe" at {@code i} speaks of: the word or list before it, and what it is "for" or "to". */
        private void promise(List<Word> clause, int i) {
            List<String> before = new ArrayList<>();
            if (i > 0 && !clause.get(i - 1).denied() && isSubject(clause.get(i - 1).stem())) {
                before.add(clause.get(i - 1).stem());
                if (i > 1 && JOINS.contains(clause.get(i - 2).stem())) { // "dishwasher, microwave and oven safe"
                    for (int j = i - 3; j >= Math.max(0, i - 6) && isSubject(clause.get(j).stem()); j--) {
                        before.add(clause.get(j).stem());
                    }
                }
            }
            List<String> after = new ArrayList<>();
            if (i + 1 < clause.size() && AGAINST.contains(clause.get(i + 1).stem())) { // "safe for the dishwasher and oven"
                int j = i + 1;
                do {
                    j++;
                    while (j < clause.size() && (FILLERS.contains(clause.get(j).stem()) || AGAINST.contains(clause.get(j).stem())
                            || USES.contains(clause.get(j).stem()))) {
                        j++;
                    }
                    if (j < clause.size() && isSubject(clause.get(j).stem())) {
                        after.add(clause.get(j).stem());
                    }
                } while (++j < clause.size() && JOINS.contains(clause.get(j).stem()));
            }
            if (before.isEmpty() && after.isEmpty() && i + 1 < clause.size()) { // "safe baby bowl"
                String next = clause.get(i + 1).stem();
                if (isSubject(next) && !JOINS.contains(next)) {
                    before.add(next);
                }
            }
            String promise = clause.get(i).stem();
            Stream.concat(before.stream(), after.stream()).forEach(subject -> holds.add(subject + " " + promise));
            // "a mug safe for the dishwasher" promises the dishwasher, not the mug
            (after.isEmpty() ? before : after).forEach(subject -> asks.add(subject + " " + promise));
        }

        /** "hand painted", "made in X", "X made", "plus size": two words that state a fact only together. */
        private void phrase(List<Word> clause, int i) {
            String word = clause.get(i).stem();
            String next = i + 1 < clause.size() && !clause.get(i + 1).denied() ? clause.get(i + 1).stem() : "";
            if (word.equals("hand") && CRAFTS.contains(next) || PAIRS.contains(word + " " + next)) {
                both(word + " " + next);
            }
            if (!word.equals("made")) {
                return;
            }
            if (next.equals("in")) {
                int j = i + 2;
                while (j < clause.size() && (FILLERS.contains(clause.get(j).stem()) || clause.get(j).stem().equals("our"))) {
                    j++;
                }
                if (j < clause.size()) {
                    both("made " + clause.get(j).stem());
                }
            }
            String before = i > 0 && !clause.get(i - 1).denied() ? clause.get(i - 1).stem() : "";
            if (!before.isEmpty() && !before.equals("hand") && !JOINS.contains(before) && isSubject(before)) {
                holds.add("made " + before);
                if (!PREPOSITIONS.contains(next)) {
                    asks.add("made " + before);
                }
            }
        }

        private void both(String phrase) {
            holds.add(phrase);
            asks.add(phrase);
        }

        private void count(List<Word> all) {
            String[] after = new String[all.size()];
            String next = null;
            for (int i = all.size() - 1; i >= 0; i--) {
                after[i] = next;
                String stem = all.get(i).stem();
                if (!isNumber(stem) && !LISTED.contains(stem)) {
                    next = stem;
                }
            }
            for (int i = 0; i < all.size(); i++) {
                String number = all.get(i).stem();
                if (all.get(i).denied() || !isNumber(number)) {
                    continue;
                }
                String before = i > 0 ? all.get(i - 1).stem() : null;
                // the 50 of "2 boxes of 50 envelopes" counts envelopes, not boxes
                String of = i > 1 && before.equals("of") && !(i > 2 && isNumber(all.get(i - 3).stem())) ? all.get(i - 2).stem()
                        : null;
                counts.add(new Count(number, before, after[i], of));
                Set<String> units = counted.computeIfAbsent(number, key -> new HashSet<>());
                Set<String> near = beside.computeIfAbsent(number, key -> new HashSet<>());
                Stream.of(after[i], of).filter(word -> word != null).forEach(units::add);
                Stream.of(before, after[i], of).filter(word -> word != null).forEach(near::add);
                if (before == null && after[i] == null) {
                    near.add("*");
                }
            }
        }
    }

    static Facts facts(ObjectNode listing) {
        Facts facts = new Facts();
        texts(listing).forEach(facts::read);
        return facts;
    }

    /**
     * Null when {@code proposed} states and denies nothing the listing does not, compared with {@code current}, the text it
     * replaces; otherwise the fixed phrase that says why not.
     */
    static String problem(String proposed, String current, Facts facts) {
        Facts now = new Facts();
        now.read(proposed);
        Facts was = new Facts();
        was.read(current);
        for (Word word : was.words) {
            // the word right after a denial, or a claim anywhere in its reach, may not come back as a statement
            if (word.denied() && !FILLERS.contains(word.stem())
                    && (word.first() || CLAIMS.contains(word.stem()) || ABSENCES.contains(word.stem()))
                    && now.stated.contains(word.stem()) && !was.stated.contains(word.stem())) {
                return NEGATION;
            }
        }
        for (Word word : now.words) {
            boolean listed = (word.denied() ? facts.denied : facts.stated).contains(word.stem())
                    || (word.denied() ? was.denied : was.stated).contains(word.stem());
            if (!listed) {
                if (isNumber(word.stem())) {
                    return NUMBER;
                }
                // "gluten free", "no nuts", "no assembly": a denial of its own is a claim as well, and so is stating
                // what the listing says it is without
                if (CLAIMS.contains(word.stem())
                        || word.denied() && (ABSENCES.contains(word.stem()) || word.first() && !FILLERS.contains(word.stem()))
                        || !word.denied() && ABSENCES.contains(word.stem()) && facts.denied.contains(word.stem())) {
                    return CLAIM;
                }
                // any other word the listing only ever denies: "not suitable for outdoor use" gives no "outdoor sticker"
                if (!word.denied() && !FILLERS.contains(word.stem()) && !LINKING.contains(word.stem())
                        && facts.forbidden.contains(word.stem())) {
                    return NEGATION;
                }
            }
        }
        Set<String> said = Stream.concat(now.stated.stream(), now.denied.stream()).collect(Collectors.toSet());
        if (now.counts.stream().anyMatch(count -> !counts(count, said, facts, was))) {
            return NUMBER;
        }
        for (var material : now.materials.entrySet()) {
            Set<Set<String>> here = was.materials.getOrDefault(material.getKey(), Set.of());
            Set<Set<String>> anywhere = facts.materials.getOrDefault(material.getKey(), Set.of());
            for (Set<String> limits : material.getValue()) {
                // what limits it, in the listing and in the text replaced, must still be said
                if (Stream.concat(anywhere.stream(), here.stream()).noneMatch(limits::containsAll)
                        || !here.isEmpty() && here.stream().noneMatch(limits::containsAll)) {
                    return CLAIM;
                }
            }
        }
        for (String phrase : now.asks) {
            if (!facts.holds.contains(phrase) && !was.holds.contains(phrase)) {
                return CLAIM;
            }
        }
        return null;
    }

    /** Whether the number still counts what it counts in the listing: "15 days" is not "15 oz". */
    private static boolean counts(Count count, Set<String> said, Facts facts, Facts was) {
        Set<String> units = union(facts.counted.get(count.number()), was.counted.get(count.number()));
        if (count.of() != null && units.contains(count.of())) {
            return true;
        }
        // "a set of 12" counts sets, so the listing has to count its 12 the same way
        if (count.of() != null && count.after() == null && !units.isEmpty()) {
            return false;
        }
        // a number the listing puts nothing after is a label ("size 10", "silver 925"): a neighbor kept is enough
        if (!units.isEmpty() && count.after() != null && isSubject(count.after())) {
            return units.contains(count.after());
        }
        Set<String> near = union(facts.beside.get(count.number()), was.beside.get(count.number()));
        return near.contains("*")
                || near.stream().anyMatch(word -> !FILLERS.contains(word) && !JOINS.contains(word) && said.contains(word));
    }

    private static Set<String> union(Set<String> one, Set<String> other) {
        Set<String> out = new HashSet<>(one == null ? Set.of() : one);
        if (other != null) {
            out.addAll(other);
        }
        return out;
    }

    /** The words of {@code proposed} that {@code original} does not have anywhere, as written: what the seller is asked to confirm. */
    public static List<String> newWords(ObjectNode original, ObjectNode proposed) {
        Set<String> had = texts(original).stream().flatMap(text -> words(prepared(text)).stream()).collect(Collectors.toSet());
        Set<String> out = new LinkedHashSet<>();
        for (String text : texts(proposed)) {
            for (String token : tokens(prepared(text))) {
                if (!normal(token).allMatch(had::contains)) {
                    out.add(token);
                }
            }
        }
        return List.copyOf(out);
    }

    /** One clause, word by word, with what each negation and "X free" in it denies. */
    private static List<Word> clause(List<String> words) {
        boolean[] absent = absent(words);
        List<Word> out = new ArrayList<>();
        int reach = 0; // how many of the words that follow are denied
        boolean first = false;
        boolean loose = false;
        for (int i = 0; i < words.size(); i++) {
            // the "free" of "X free" is part of the denial of X, not a claim of its own
            if (i == 0 || !(words.get(i).equals("free") && absent[i - 1])) {
                out.add(new Word(words.get(i), reach > 0 || absent[i], first || absent[i], loose && !first, limits(words, i)));
            }
            reach--;
            first = first && (FILLERS.contains(words.get(i)) || LINKING.contains(words.get(i)));
            int denies = denies(words, i);
            if (denies > 0) {
                reach = Math.max(reach, denies);
                first = true;
                loose = words.get(i).equals("no") && i + 1 < words.size() && ABSENCES.contains(words.get(i + 1));
            }
        }
        return out;
    }

    /** Which words the clause says are absent: "lead free", "lead and cadmium free", "paraben sulfate free". */
    private static boolean[] absent(List<String> words) {
        boolean[] absent = new boolean[words.size()];
        for (int i = words.size() - 1; i >= 0; i--) {
            String word = words.get(i);
            if (i + 1 < words.size() && words.get(i + 1).equals("free") && isSubject(word)) {
                String after = i + 2 < words.size() ? words.get(i + 2) : "";
                // "free of lead" speaks of the lead; "lead free shipping" offers shipping; a "cruelty free gift" has no cruelty
                absent[i] = !after.equals("of") && !after.equals("from") && !OFFERS.contains(after)
                        && (!PRESENTS.contains(after) || removable(word));
            } else if (removable(word) && i + 1 < words.size()) {
                boolean joined = JOINS.contains(words.get(i + 1)) && i + 2 < words.size();
                int next = joined ? i + 2 : i + 1;
                absent[i] = absent[next] && (joined ? removable(words.get(next))
                        : ABSENCES.contains(word) && ABSENCES.contains(words.get(next)));
            }
        }
        return absent;
    }

    private static boolean removable(String word) {
        return ABSENCES.contains(word) || MATERIALS.contains(word);
    }

    private static Set<String> limits(List<String> words, int i) {
        String material = words.get(i);
        if (!MATERIALS.contains(material)) {
            return Set.of();
        }
        Set<String> limits = new HashSet<>();
        if (i > 0 && BEFORE.contains(words.get(i - 1))) {
            limits.add(words.get(i - 1));
        }
        // "faux distressed dark brown leather": it can stand further back, up to a material it may speak of instead
        for (int j = i - 2; j >= Math.max(0, i - 6) && !MATERIALS.contains(words.get(j + 1)); j--) {
            if (FAKES.contains(words.get(j))) {
                limits.add(words.get(j));
            }
        }
        if (i > 1 && words.get(i - 2).equals("man") && words.get(i - 1).equals("made")) {
            limits.add("man");
        }
        if (i + 1 < words.size() && AFTER.contains(words.get(i + 1))) {
            limits.add(words.get(i + 1));
        }
        int in = i - 1; // the "in" of "plated in 24k gold"
        while (in > 0 && in > i - 4 && (isNumber(words.get(in)) || KARAT.contains(words.get(in)))) {
            in--;
        }
        if (in > 0 && (words.get(in).equals("in") || words.get(in).equals("with")) && COATS.contains(words.get(in - 1))) {
            limits.add(words.get(in - 1));
        }
        if (i > 0 && words.get(i - 1).equals("color") && METALS.contains(material)) {
            limits.add("color");
        }
        limits.removeIf(limit -> ONLY.containsKey(limit) && !ONLY.get(limit).contains(material));
        return limits;
    }

    private static boolean isSubject(String word) {
        return !NO_SUBJECT.contains(word) && !isNumber(word);
    }

    /** The words of each clause. A comma ends one, except inside a list: "oven, microwave, or freezer". */
    private static List<List<String>> clauses(String text) {
        List<List<String>> out = new ArrayList<>();
        for (String sentence : SENTENCE.split(text)) {
            List<List<String>> parts = COMMA.splitAsStream(sentence).map(RewriteFacts::words).filter(part -> !part.isEmpty()).toList();
            if (parts.stream().skip(1).anyMatch(part -> item(part, "or", "nor"))) {
                out.add(flat(parts));
                continue;
            }
            int forbidden = -1; // where "not for ..." or "do not use ..." starts a list
            for (int k = 0; k < parts.size() && forbidden < 0; k++) {
                forbidden = forbids(parts.get(k)) ? k : -1;
            }
            if (forbidden >= 0 && (parts.stream().skip(forbidden + 1).anyMatch(part -> item(part, "and"))
                    // "not suitable for babies, toddlers, pets"
                    || parts.size() > forbidden + 1 && parts.stream().skip(forbidden + 1)
                            .allMatch(part -> part.size() == 1 && !isNumber(part.getFirst())))) {
                out.addAll(parts.subList(0, forbidden));
                out.add(flat(parts.subList(forbidden, parts.size())));
                continue;
            }
            int shared = 0; // the parts up to here share their last word: "dishwasher, microwave and oven safe"
            for (int k = 1; k < parts.size(); k++) {
                List<String> part = parts.get(k);
                if (part.size() <= 6 && part.stream().anyMatch(JOINS::contains) && SHARED.contains(part.getLast())) {
                    shared = k + 1;
                }
            }
            if (shared > 0 && flat(parts.subList(0, shared)).stream().noneMatch(RewriteFacts::negates)) {
                out.add(flat(parts.subList(0, shared)));
                out.addAll(parts.subList(shared, parts.size()));
            } else {
                out.addAll(parts);
            }
        }
        return out;
    }

    private static List<String> flat(List<List<String>> parts) {
        return parts.stream().flatMap(List::stream).toList();
    }

    /** A short later item of a list; one with a number is a size, not an item. */
    private static boolean item(List<String> part, String... joining) {
        return part.size() <= 4 && part.stream().noneMatch(RewriteFacts::isNumber) && Stream.of(joining).anyMatch(part::contains);
    }

    /** "not suitable for children", "do not use in the oven", "avoid the dishwasher": what follows a comma is forbidden too. */
    private static boolean forbids(List<String> part) {
        boolean no = false;
        for (String word : part) {
            no = no || negates(word);
            if (no && (word.equals("for") || word.equals("in") || word.equals("into") || word.equals("use"))) {
                return true;
            }
        }
        return !part.isEmpty() && part.getFirst().equals("avoid");
    }

    private static boolean answersNo(List<String> words) {
        return words.size() <= 5 && ANSWERS.containsAll(words)
                && words.stream().anyMatch(word -> word.equals("nope") || negates(word));
    }

    private static boolean negates(String word) {
        return NEGATIONS.contains(word) || word.endsWith("n't") || word.endsWith("n’t");
    }

    /** How many words the word at {@code i} denies: none, the next one, or all that follow in its clause. */
    private static int denies(List<String> words, int i) {
        String word = words.get(i);
        String next = i + 1 < words.size() ? words.get(i + 1) : "";
        if (word.equals("free")) {
            // "free of lead", "free from latex"
            return next.equals("of") || next.equals("from") ? words.size() : 0;
        }
        if (word.equals("reach") && next.equals("of") || word.equals("away") && next.equals("from")) {
            return words.size(); // "keep out of reach of children"
        }
        if (!negates(word) || IDIOMS.contains(word + " " + next) || i > 0 && words.get(i - 1).equals("why")) {
            return 0;
        }
        if (word.equals("no") && next.equals("1")) {
            return 0; // "No 1" is a boast, not a denial; "no 925 silver" is one
        }
        // "non-slip" and "never give up" deny one word; "not", "without" and "isn't" the rest of the clause
        boolean one = word.equals("non") || word.equals("no") && NAMED_WITH_NO.contains(next)
                || word.equals("never") && (next.equals("give") || next.equals("forget"))
                // "batteries not included", "do not disturb"; "not included: the frame" still denies the frame
                || word.equals("not") && i > 0 && ONE_AFTER_NOT.contains(next);
        return one ? 1 : words.size();
    }

    private static boolean isNumber(String word) {
        int type = Character.getType(word.codePointAt(0));
        return type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER;
    }

    /** Every text of a listing that states something. */
    static List<String> texts(ObjectNode listing) {
        List<String> out = new ArrayList<>();
        listing.fields().forEachRemaining(field -> {
            if (!NOT_TEXT.contains(field.getKey())) {
                collect(field.getValue(), out);
            }
        });
        return out;
    }

    private static void collect(JsonNode node, List<String> into) {
        if (node.isTextual()) {
            into.add(node.textValue());
        } else {
            node.forEach(child -> collect(child, into));
        }
    }

    /** The text without its markup, with the spellings that would split or end a sentence wrongly put right. */
    private static String prepared(String text) {
        String out = TAG.matcher(LINE_TAG.matcher(text).replaceAll("\n")).replaceAll(" ").replace("&amp;", "&").replace("&nbsp;", " ");
        out = APOSTROPHE.matcher(out).replaceAll("'").replace("&", " and ");
        out = DOTTED.matcher(US.matcher(out).replaceAll("usa ")).replaceAll(match -> match.group().replace(".", "") + " ");
        out = MADE_IN_US.matcher(US_MADE.matcher(out).replaceAll("usa made")).replaceAll("$1 in usa");
        out = LABEL.matcher(NUMBER_SIGN.matcher(out).replaceAll("number ")).replaceAll(" ");
        out = INCHES.matcher(NO_MARK.matcher(out).replaceAll(" no ")).replaceAll("$1 inch ");
        out = BY_HAND.matcher(THOUSANDS.matcher(out).replaceAll("")).replaceAll("hand $1");
        out = lists(COLOR.matcher(out).replaceAll("color "));
        return RUNS_ON.matcher(ASIDE.matcher(out).replaceAll(" ")).replaceAll("$1$2$3 ");
    }

    /** The lines listed under "not suitable for:" or "do not use in:" are forbidden with it. */
    private static String lists(String text) {
        if (text.indexOf(':') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean open = false; // under a line that forbids and ends with a colon
        Boolean bulleted = null; // whether its items carry a bullet, known at the first
        for (String line : text.split("\n")) {
            String item = line.strip();
            if (open) {
                if (item.isEmpty()) {
                    continue; // a list in HTML has blank lines between its items
                }
                boolean bullet = BULLETS.indexOf(item.charAt(0)) >= 0;
                bulleted = bulleted == null ? bullet : bulleted;
                if (bulleted ? bullet : item.length() <= 40 && !item.endsWith(":")
                        && words(item).stream().noneMatch(PROMISES::contains)) {
                    out.append(' ').append(unpunctuated(bullet ? item.substring(1) : item));
                    continue;
                }
                open = false;
            }
            out.append('\n').append(line);
            if (item.endsWith(":") && words(item).stream().anyMatch(RewriteFacts::negates)) {
                out.setLength(out.lastIndexOf(":"));
                open = true;
                bulleted = null;
            }
        }
        return out.toString();
    }

    private static String unpunctuated(String item) {
        int end = item.length();
        while (end > 0 && ".;,!".indexOf(item.charAt(end - 1)) >= 0) {
            end--;
        }
        return item.substring(0, end);
    }

    private static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    private static List<String> words(String text) {
        return tokens(text).stream().flatMap(RewriteFacts::normal).toList();
    }

    private static Stream<String> normal(String token) {
        Matcher joined = JOINED.matcher(token);
        if (joined.matches()) {
            return Stream.of(one(joined.group(1)), joined.group(2));
        }
        if (token.length() > 5 && token.startsWith("non") && !token.startsWith("nonn")) {
            return Stream.of("non", one(token.substring(3))); // "nontoxic" is "non-toxic"; "nonna" is a grandmother
        }
        return Stream.of(one(token));
    }

    private static String one(String word) {
        String stem = stem(word);
        return SAME.getOrDefault(stem, stem).replace("personalis", "personaliz").replace("customis", "customiz");
    }

    /** A possessive and one plural off, so that "baby's", "babies" and "baby" are one word, as "inches" and "inch" are. */
    private static String stem(String word) {
        if (word.endsWith("'s") || word.endsWith("’s")) {
            word = word.substring(0, word.length() - 2);
        }
        if (word.length() > 4 && word.endsWith("ies")) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.length() > 4 && (word.endsWith("ches") || word.endsWith("shes") || word.endsWith("xes") || word.endsWith("sses"))) {
            return word.substring(0, word.length() - 2);
        }
        return word.length() > 3 && word.endsWith("s") && !word.endsWith("ss") ? word.substring(0, word.length() - 1) : word;
    }

    private static Set<String> stems(String words) {
        return Stream.of(words.strip().split("\\s+")).map(RewriteFacts::one).collect(Collectors.toUnmodifiableSet());
    }
}
