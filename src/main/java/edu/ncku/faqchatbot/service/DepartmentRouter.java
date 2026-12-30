package edu.ncku.faqchatbot.service;

import edu.ncku.faqchatbot.model.FaqEntry;
import edu.ncku.faqchatbot.model.RetrievedFaq;
import edu.ncku.faqchatbot.model.RouteResponse;
import edu.ncku.faqchatbot.model.RouteResponse.Candidate;
import edu.ncku.faqchatbot.model.RouteResponse.Decision;
import edu.ncku.faqchatbot.scenario.Scenario.Topic;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class DepartmentRouter {

    // Offices scoring above this share of the best score are too close to call.
    private static final double ASK_RATIO = 0.65d;

    private final FaqRepository faqRepository;
    private final BM25Service bm25Service;
    private final FaqRelevanceGate faqRelevanceGate;
    private final QuestionRules questionRules;

    public DepartmentRouter(
            FaqRepository faqRepository,
            BM25Service bm25Service,
            FaqRelevanceGate faqRelevanceGate,
            QuestionRules questionRules
    ) {
        this.faqRepository = faqRepository;
        this.bm25Service = bm25Service;
        this.faqRelevanceGate = faqRelevanceGate;
        this.questionRules = questionRules;
    }

    public RouteResponse route(String message) {
        // Held policy questions must reach the office whose /chat path applies the hold.
        if (questionRules.isHeldForReview(message)) {
            return new RouteResponse(Decision.AUTO, List.of(new Candidate(QuestionRules.HELD_OFFICE, "")));
        }

        Optional<Topic> pickedTopic = questionRules.pickedTopic(message);
        if (pickedTopic.isPresent()) {
            return new RouteResponse(Decision.AUTO, List.of(new Candidate(pickedTopic.get().office(), "")));
        }
        if (questionRules.isOutOfScope(message)) {
            return new RouteResponse(Decision.NONE, List.of());
        }
        // "申請截止日期是什麼時候？" fits every office: ask which topic before choosing one.
        if (questionRules.lacksTopic(message)) {
            return RouteResponse.clarify(questionRules.clarifyPrompt(), questionRules.topicLabels());
        }

        List<FaqEntry> faqs = faqRepository.findAll();
        // Matches are sorted by score, so the first one seen is each office's best.
        Map<String, RetrievedFaq> bestBySource = new LinkedHashMap<>();
        for (RetrievedFaq match : bm25Service.search(questionRules.topicText(message), faqs, faqs.size())) {
            bestBySource.putIfAbsent(match.faq().source(), match);
        }

        // Same gate as /chat: never suggest an office that would refuse the question.
        List<RetrievedFaq> ranked = bestBySource.values().stream()
                .filter(match -> faqRelevanceGate.hasEvidence(message, faqRepository.findBySource(match.faq().source())))
                .toList();
        if (ranked.isEmpty()) {
            return new RouteResponse(Decision.NONE, List.of());
        }

        double cutoff = ranked.getFirst().score() * ASK_RATIO;
        // If the best match is not the office in charge of the topic, let the student choose.
        String officeInCharge = questionRules.officeOfOnlyTopic(message).orElse("");
        List<Candidate> candidates = ranked.stream()
                .filter(match -> match.score() > cutoff || match.faq().source().equals(officeInCharge))
                .map(match -> new Candidate(match.faq().source(), match.faq().question()))
                .toList();
        return new RouteResponse(candidates.size() == 1 ? Decision.AUTO : Decision.ASK, candidates);
    }
}
