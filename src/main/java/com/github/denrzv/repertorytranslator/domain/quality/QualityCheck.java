package com.github.denrzv.repertorytranslator.domain.quality;

import com.github.denrzv.repertorytranslator.domain.planning.Strategy;
import com.github.denrzv.repertorytranslator.domain.text.TopLevelSegments;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic offline risk signals for a candidate target text. An empty result means only that no signal was
 * detected, never that the translation is verified.
 */
public final class QualityCheck {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
            | Pattern.UNICODE_CHARACTER_CLASS;
    private static final String WORD_START = "\\b(?:";
    private static final String WORD_END = ")\\b";
    private static final String WORD_CHARS = "\\w*";
    private static final Pattern DIGITS = pattern("\\d+");
    private static final Pattern NEGATION_SOURCE = pattern(WORD_START
            + "no|not|never|nor|without|cannot|can't|nicht|kein|keine|keinen|keinem|keiner|keines|nie|niemals|ohne"
            + WORD_END);
    private static final Pattern NEGATION_TARGET = pattern(WORD_START
            + "не|нет|ни|никогда|без|нельзя|невозможно|отсутствует|отсутствие" + WORD_END);
    private static final Pattern DISAPPEARANCE_SOURCE = pattern(WORD_START
            + "disappear" + WORD_CHARS + "|vanish" + WORD_CHARS + "|cease" + WORD_CHARS
            + "|cessation|stops|stopped|verschwind" + WORD_CHARS + "|verschwunden|aufhör" + WORD_CHARS
            + "|hört auf" + WORD_END);
    private static final Pattern DISAPPEARANCE_TARGET = pattern(WORD_START
            + "исчеза" + WORD_CHARS + "|исчез" + WORD_CHARS + "|прекращ" + WORD_CHARS + "|прекрат" + WORD_CHARS
            + "|пропада" + WORD_CHARS + "|пропад" + WORD_CHARS
            + "|проходит|проходят|прошла|прошло|прошел|прошёл" + WORD_END);
    private static final Pattern PASSAGE_VERB = pattern("проходит|проходят|прошла|прошло|прошел|прошёл");
    private static final Pattern PASSAGE_FOLLOW = pattern(
            "\\s+(?:слева|справа|сверху|снизу|вдоль)\\b");
    private static final Pattern LATIN_WORD = pattern(
            "(?<![\\p{L}\\p{N}])[\\p{IsLatin}]{3,}(?![\\p{L}\\p{N}])");

    private static final List<Cue> SIDE_CUES = List.of(
            new Cue(pattern(WORD_START + "left|left-sided|links|linke|linken|linker|linkes|linksseitig"
                    + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "лев" + WORD_CHARS + "|слева|влево|налево" + WORD_END)),
            new Cue(pattern(WORD_START + "right|right-sided|rechts|rechte|rechten|rechter|rechtes|rechtsseitig"
                    + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "прав(?:ый|ая|ое|ые|ого|ой|ом|ую|ых|ым|ыми|а|о|ее|ей)?"
                            + "|справа|вправо|направо" + WORD_END)));

    private static final List<Cue> TIME_CUES = List.of(
            new Cue(pattern(WORD_START + "morning|mornings|morgens|vormittag" + WORD_CHARS + "|früh" + WORD_END),
                    pattern(WORD_START + "утр(?:о|а|у|ом|е)|утренн" + WORD_CHARS + "|утром" + WORD_END)),
            new Cue(pattern(WORD_START + "evening|evenings|abend" + WORD_CHARS + "|abends" + WORD_END),
                    pattern(WORD_START + "вечер" + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "night|nights|nightly|nacht" + WORD_CHARS + "|nachts|nächtlich"
                    + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "ноч" + WORD_CHARS + "|ночью" + WORD_END)));

    private static final List<Cue> MODALITY_CUES = List.of(
            new Cue(pattern(WORD_START + "better|ameliorat" + WORD_CHARS + "|improv" + WORD_CHARS
                    + "|besser" + WORD_CHARS + "|gebessert|reliev" + WORD_CHARS + "|relief|erleichter"
                    + WORD_CHARS + "|linder" + WORD_CHARS + "|gelindert" + WORD_END),
                    pattern(WORD_START + "лучше|улучш" + WORD_CHARS + "|облегч" + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "worse|aggravat" + WORD_CHARS
                    + "|schlimmer|schlechter|verschlimmer" + WORD_CHARS + "|verschlechter" + WORD_CHARS
                    + "|increas" + WORD_CHARS + "|intensif" + WORD_CHARS + "|verstärk" + WORD_CHARS
                    + "|zunehm" + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "хуже|ухудш" + WORD_CHARS + "|усилива" + WORD_CHARS + "|усилени"
                            + WORD_CHARS + WORD_END)));

    private static final List<Cue> ANATOMY_CUES = List.of(
            new Cue(pattern(WORD_START + "abdomen|abdominal|belly|bauch" + WORD_CHARS + "|unterleib"
                    + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "живот(?!н)" + WORD_CHARS + "|брюшн" + WORD_CHARS + "|абдоминальн"
                            + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "stomach|gastric|magen" + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "желуд" + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "intestin" + WORD_CHARS + "|bowel" + WORD_CHARS + "|darm"
                    + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "кишк" + WORD_CHARS + "|кишечн" + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "chest|thorax|thoracic|brust" + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "груд" + WORD_CHARS + WORD_END)),
            new Cue(pattern(WORD_START + "head|kopf" + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "голов(?:а|ы|е|у|ой|ном|ная|ные)" + WORD_END)),
            new Cue(pattern(WORD_START + "throat|hals" + WORD_CHARS + "|kehl" + WORD_CHARS + WORD_END),
                    pattern(WORD_START + "горл" + WORD_CHARS + WORD_END)));

    private record Cue(Pattern source, Pattern target) {
    }

    private QualityCheck() {
    }

    /** Returns the per-text risk flags for a tree-label candidate, sorted in enum order. */
    public static List<QualityFlag> check(String sourceText, List<String> ancestors, String targetText) {
        return check(sourceText, ancestors, targetText, Strategy.TREE_LABEL);
    }

    /** Returns the distinct risk flags detected for the candidate, sorted in enum order. */
    public static List<QualityFlag> check(String sourceText, List<String> ancestors, String targetText,
            Strategy strategy) {
        return check(sourceText, ancestors, targetText, strategy, false);
    }

    /**
     * Returns the distinct risk flags for a candidate; {@code segmentStrategy} marks a flat row planned with the
     * segment strategy, whose unit is a {@code TREE_LABEL}, for {@code SEGMENTS_MERGED}.
     */
    public static List<QualityFlag> check(String sourceText, List<String> ancestors, String targetText,
            Strategy strategy, boolean segmentStrategy) {
        String source = safe(sourceText);
        String target = safe(targetText);
        List<String> ancestorLabels = ancestorLabels(ancestors);
        EnumSet<QualityFlag> flags = EnumSet.noneOf(QualityFlag.class);
        if (numbersDiffer(source, target)) {
            flags.add(QualityFlag.NUMBER);
        }
        if (negationDropped(source, target)) {
            flags.add(QualityFlag.NEGATION);
        }
        if (pairedViolation(SIDE_CUES, source, ancestorLabels, target)) {
            flags.add(QualityFlag.SIDE);
        }
        if (pairedViolation(TIME_CUES, source, ancestorLabels, target)) {
            flags.add(QualityFlag.TIME);
        }
        if (pairedViolation(MODALITY_CUES, source, ancestorLabels, target)) {
            flags.add(QualityFlag.MODALITY);
        }
        if (reliefStrength(source, ancestorLabels, target)) {
            flags.add(QualityFlag.RELIEF_STRENGTH);
        }
        if (addedAnatomy(source, ancestorLabels, target)) {
            flags.add(QualityFlag.ADDED_ANATOMY);
        }
        if (hasScript(target)) {
            flags.add(QualityFlag.SCRIPT);
        }
        if ((strategy == Strategy.FLAT_PATH || segmentStrategy) && segmentsMerged(source, target)) {
            flags.add(QualityFlag.SEGMENTS_MERGED);
        }
        return List.copyOf(flags);
    }

    private static boolean segmentsMerged(String source, String target) {
        return TopLevelSegments.split(target).size() < TopLevelSegments.split(source).size();
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, FLAGS);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static List<String> ancestorLabels(List<String> ancestors) {
        if (ancestors == null) {
            return List.of();
        }
        List<String> labels = new ArrayList<>(ancestors.size());
        for (String ancestor : ancestors) {
            labels.add(safe(ancestor));
        }
        return labels;
    }

    private static boolean numbersDiffer(String source, String target) {
        return !digitCounts(source).equals(digitCounts(target));
    }

    private static Map<String, Integer> digitCounts(String text) {
        Matcher matcher = DIGITS.matcher(text);
        Map<String, Integer> counts = new TreeMap<>();
        while (matcher.find()) {
            counts.merge(matcher.group(), 1, Integer::sum);
        }
        return counts;
    }

    private static boolean negationDropped(String source, String target) {
        return NEGATION_SOURCE.matcher(source).find() && !NEGATION_TARGET.matcher(target).find();
    }

    private static boolean pairedViolation(List<Cue> cues, String source, List<String> ancestors, String target) {
        Set<Cue> sourceCues = sourceConcepts(cues, source);
        Set<Cue> targetCues = targetConcepts(cues, target);
        if (!targetCues.containsAll(sourceCues)) {
            return true;
        }
        Set<Cue> allowed = new HashSet<>(sourceCues);
        allowed.addAll(ancestorConcepts(cues, ancestors));
        return !targetCues.stream().allMatch(allowed::contains);
    }

    private static Set<Cue> sourceConcepts(List<Cue> cues, String text) {
        Set<Cue> found = new HashSet<>();
        for (Cue cue : cues) {
            if (cue.source().matcher(text).find()) {
                found.add(cue);
            }
        }
        return found;
    }

    private static Set<Cue> ancestorConcepts(List<Cue> cues, List<String> ancestors) {
        Set<Cue> found = new HashSet<>();
        for (String ancestor : ancestors) {
            found.addAll(sourceConcepts(cues, ancestor));
        }
        return found;
    }

    private static Set<Cue> targetConcepts(List<Cue> cues, String text) {
        Set<Cue> found = new HashSet<>();
        for (Cue cue : cues) {
            if (cue.target().matcher(text).find()) {
                found.add(cue);
            }
        }
        return found;
    }

    private static boolean reliefStrength(String source, List<String> ancestors, String target) {
        int targetMatches = disappearanceTargetMatches(target);
        if (targetMatches == 0) {
            return false;
        }
        int sourceMatches = disappearanceSourceMatches(source);
        for (String ancestor : ancestors) {
            sourceMatches += disappearanceSourceMatches(ancestor);
        }
        return targetMatches > sourceMatches;
    }

    private static int disappearanceTargetMatches(String target) {
        Matcher matcher = DISAPPEARANCE_TARGET.matcher(target);
        int matches = 0;
        while (matcher.find()) {
            if (!isPassageUse(target, matcher)) {
                matches++;
            }
        }
        return matches;
    }

    private static boolean isPassageUse(String target, Matcher matcher) {
        if (!PASSAGE_VERB.matcher(matcher.group()).matches()) {
            return false;
        }
        return PASSAGE_FOLLOW.matcher(target).region(matcher.end(), target.length()).lookingAt();
    }

    private static int disappearanceSourceMatches(String text) {
        Matcher matcher = DISAPPEARANCE_SOURCE.matcher(text);
        int matches = 0;
        while (matcher.find()) {
            matches++;
        }
        return matches;
    }

    private static boolean addedAnatomy(String source, List<String> ancestors, String target) {
        for (Cue cue : ANATOMY_CUES) {
            if (cue.target().matcher(target).find() && !anyMatch(cue.source(), source, ancestors)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyMatch(Pattern pattern, String source, List<String> ancestors) {
        if (pattern.matcher(source).find()) {
            return true;
        }
        for (String ancestor : ancestors) {
            if (pattern.matcher(ancestor).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasScript(String target) {
        Matcher matcher = LATIN_WORD.matcher(target);
        int words = 0;
        while (matcher.find()) {
            if (!followedByPeriod(target, matcher.end())) {
                words++;
                if (words >= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean followedByPeriod(String target, int end) {
        return end < target.length() && target.charAt(end) == '.';
    }
}
