package edu.ncku.faqchatbot.service;

import edu.ncku.faqchatbot.model.FaqEntry;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/** The original gate only knows campus terms; this one also accepts the scenario's own topic terms. */
@Component
@Primary
public class ScenarioRelevanceGate extends FaqRelevanceGate {

    private final QuestionRules questionRules;

    public ScenarioRelevanceGate(QuestionRules questionRules) {
        this.questionRules = questionRules;
    }

    @Override
    public boolean hasEvidence(String question, List<FaqEntry> faqs) {
        return super.hasEvidence(question, faqs) || questionRules.sharesTopic(question, faqs);
    }
}
