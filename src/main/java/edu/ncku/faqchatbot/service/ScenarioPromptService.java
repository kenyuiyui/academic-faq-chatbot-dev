package edu.ncku.faqchatbot.service;

import edu.ncku.faqchatbot.model.RetrievedFaq;
import edu.ncku.faqchatbot.scenario.Scenario;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.List;

/** Swaps who the assistant is; every other rule of the original prompt stays. */
@Service
@Primary
public class ScenarioPromptService extends PromptService {

    static final String ORIGINAL_ROLE = "an academic assistant helping students with university policy questions";

    private final Scenario scenario;

    public ScenarioPromptService(Scenario scenario) {
        this.scenario = scenario;
    }

    @Override
    public String buildPrompt(String userQuestion, List<RetrievedFaq> matches) {
        String prompt = super.buildPrompt(userQuestion, matches);
        return scenario.assistantRole() == null ? prompt : prompt.replace(ORIGINAL_ROLE, scenario.assistantRole());
    }
}
