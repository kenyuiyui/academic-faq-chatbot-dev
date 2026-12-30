package edu.ncku.faqchatbot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ncku.faqchatbot.model.FaqEntry;
import edu.ncku.faqchatbot.scenario.Scenario;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** Serves the FAQ files listed by the scenario instead of the built-in list. */
@Component
@Primary
public class ScenarioFaqRepository extends FaqRepository {

    private static final Logger log = LoggerFactory.getLogger(ScenarioFaqRepository.class);

    private final List<FaqEntry> faqs;

    public ScenarioFaqRepository(ObjectMapper objectMapper, Scenario scenario) {
        super(objectMapper);
        this.faqs = scenario.faqFiles().stream()
                .flatMap(file -> Arrays.stream(Scenario.read(objectMapper, file, FaqEntry[].class)))
                .toList();
        warnAboutGaps(scenario);
    }

    @Override
    public List<FaqEntry> findAll() {
        return faqs;
    }

    @Override
    public List<FaqEntry> findBySource(String source) {
        return faqs.stream().filter(faq -> source.equals(faq.source())).toList();
    }

    /** Data problems should not stop the demo, but the person editing the scenario needs to see them. */
    private void warnAboutGaps(Scenario scenario) {
        faqs.stream().map(FaqEntry::source).distinct()
                .filter(source -> !scenario.hasOffice(source))
                .forEach(source -> log.warn("場景 {}：FAQ 的單位「{}」不在 offices 裡，畫面上選不到", scenario.id(), source));
        scenario.topics().stream()
                .filter(topic -> findBySource(topic.office()).stream()
                        .noneMatch(faq -> topic.terms().stream().anyMatch(faq.question()::contains)))
                .forEach(topic -> log.warn("場景 {}：業務「{}」在 {} 找不到對應的 FAQ",
                        scenario.id(), topic.label(), topic.office()));
    }
}
