package edu.ncku.faqchatbot.service;

import edu.ncku.faqchatbot.model.FaqEntry;
import edu.ncku.faqchatbot.scenario.Scenario;
import edu.ncku.faqchatbot.scenario.Scenario.Topic;
import edu.ncku.faqchatbot.scenario.Scenario.Wording;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Reads a question using the scenario's wording: which topic it names, or that it names none. */
@Component
public class QuestionRules {

    /** The office whose /chat path holds conflicting policy questions; see docs/faq-review.md. */
    static final String HELD_OFFICE = "彈性學制辦公室";

    private final Scenario scenario;
    private final Wording wording;
    private final Set<String> topicTerms;
    private final Pattern topicOrFormWord;

    public QuestionRules(Scenario scenario, Wording wording) {
        this.scenario = scenario;
        this.wording = wording;
        this.topicTerms = scenario.topics().stream()
                .flatMap(topic -> topic.terms().stream())
                .collect(Collectors.toUnmodifiableSet());
        // Longest first, so 學生證 (topic) is recognised before 學生 (form word).
        this.topicOrFormWord = Pattern.compile(
                Stream.of(topicTerms, wording.formWords(), scenario.formWords())
                        .flatMap(words -> words.stream())
                        .sorted(Comparator.comparingInt(String::length).reversed())
                        .map(Pattern::quote)
                        .collect(Collectors.joining("|")));
    }

    /** Conflicting policy, waiting for a person to confirm. Never answered, whichever office is picked. */
    public boolean isHeldForReview(String question) {
        return scenario.hasOffice(HELD_OFFICE) && ChatService.requiresPolicyReview(question, HELD_OFFICE);
    }

    public String clarifyPrompt() {
        return scenario.clarifyPrompt();
    }

    public List<String> topicLabels() {
        return scenario.topics().stream().map(Topic::label).toList();
    }

    /** The topic picked after being asked back; the page sends "轉系：原本的問題". */
    public Optional<Topic> pickedTopic(String question) {
        return scenario.topics().stream()
                .filter(topic -> question.startsWith(topic.label() + "："))
                .findFirst();
    }

    /** The office in charge, when the question names exactly one known topic. */
    public Optional<String> officeOfOnlyTopic(String question) {
        List<Topic> named = scenario.topics().stream().filter(topic -> containsAny(question, topic.terms())).toList();
        return named.size() == 1 ? Optional.of(named.getFirst().office()) : Optional.empty();
    }

    /** True when the question and at least one FAQ title name the same topic term. */
    public boolean sharesTopic(String question, List<FaqEntry> faqs) {
        return question != null && faqs != null && topicTerms.stream()
                .filter(question::contains)
                .anyMatch(term -> faqs.stream().anyMatch(faq -> faq.question().contains(term)));
    }

    /** The question with "how / when / apply / deadline" wording blanked out: what it is about. */
    public String topicText(String question) {
        return topicOrFormWord.matcher(question).replaceAll(match ->
                topicTerms.contains(match.group()) ? match.group() : " ".repeat(match.group().length()));
    }

    /** True when only form wording is left, so no office can be inferred: ask back instead of guessing. */
    public boolean lacksTopic(String question) {
        return topicText(question).chars()
                .filter(Character::isLetterOrDigit)
                .filter(ch -> wording.formChars().indexOf(ch) < 0)
                .count() < 2;
    }

    /** An out-of-scope word counts only if no known topic is mentioned (宿舍門禁刷不過學生證 stays in scope). */
    public boolean isOutOfScope(String question) {
        return containsAny(question, scenario.outOfScope()) && !containsAny(question, topicTerms);
    }

    public boolean asksForDeadline(String question) {
        return containsAny(question, wording.deadlineWords());
    }

    private static boolean containsAny(String text, Iterable<String> words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
