package edu.ncku.faqchatbot.service;

import edu.ncku.faqchatbot.model.ChatResponse;
import edu.ncku.faqchatbot.model.FaqEntry;
import edu.ncku.faqchatbot.model.SourceReference;
import edu.ncku.faqchatbot.scenario.Scenario;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wraps the original /chat flow without changing it. Adds reminders that are
 * decided by code, not by the model: deadline not on file or already past, and
 * records that carry no official link.
 */
@Service
@Primary
public class GuidedChatService extends ChatService {

    // The refusal wording ChatService uses for every campus office.
    private static final String ORIGINAL_UNCERTAIN_REPLY = "不確定，請聯絡系辦";
    // 115年3月27日, 2027年3月27日, 2027-03-27
    private static final Pattern FULL_DATE =
            Pattern.compile("(\\d{4}|\\d{3})\\s*[年/-]\\s*(\\d{1,2})\\s*[月/-]\\s*(\\d{1,2})");
    private static final Pattern MONTH = Pattern.compile("\\d{1,2}\\s*月");

    private final QuestionRules questionRules;
    private final String uncertainReply;
    private final ChatService topicChat;
    private final Clock clock;

    @Autowired
    public GuidedChatService(
            FaqRepository faqRepository,
            HybridRetrievalService hybridRetrievalService,
            FaqRelevanceGate faqRelevanceGate,
            QueryRewriteService queryRewriteService,
            PromptService promptService,
            OllamaService ollamaService,
            RestTemplate restTemplate,
            @Value("${intent-service.url:}") String intentServiceUrl,
            @Value("${chatbot.query-rewrite.enabled:false}") boolean queryRewriteEnabled,
            @Value("${chatbot.query-rewrite.min-chars:12}") int queryRewriteMinChars,
            QuestionRules questionRules,
            Scenario scenario
    ) {
        this(faqRepository, hybridRetrievalService, faqRelevanceGate, queryRewriteService, promptService,
                ollamaService, restTemplate, intentServiceUrl, queryRewriteEnabled, queryRewriteMinChars,
                questionRules, scenario, Clock.systemDefaultZone());
    }

    GuidedChatService(
            FaqRepository faqRepository,
            HybridRetrievalService hybridRetrievalService,
            FaqRelevanceGate faqRelevanceGate,
            QueryRewriteService queryRewriteService,
            PromptService promptService,
            OllamaService ollamaService,
            RestTemplate restTemplate,
            String intentServiceUrl,
            boolean queryRewriteEnabled,
            int queryRewriteMinChars,
            QuestionRules questionRules,
            Scenario scenario,
            Clock clock
    ) {
        super(faqRepository, hybridRetrievalService, faqRelevanceGate, queryRewriteService, promptService,
                ollamaService, restTemplate, intentServiceUrl, queryRewriteEnabled && scenario.queryRewrite(),
                queryRewriteMinChars);
        this.questionRules = questionRules;
        this.uncertainReply = scenario.uncertainReply() == null ? ORIGINAL_UNCERTAIN_REPLY : scenario.uncertainReply();
        this.clock = clock;
        // Same flow, but looks only at records on the picked topic. The question is already clear: no rewrite.
        this.topicChat = new ChatService(faqRepository, new TopicRetrieval(hybridRetrievalService, questionRules),
                faqRelevanceGate, queryRewriteService, promptService, ollamaService, restTemplate, intentServiceUrl,
                false, queryRewriteMinChars);
    }

    @Override
    public ChatResponse chat(String message, String source) {
        // The hold only fires for one office; apply it whichever office was picked.
        if (questionRules.isHeldForReview(message)) {
            return super.chat(message, QuestionRules.HELD_OFFICE);
        }

        ChatResponse response = questionRules.pickedTopic(message).isPresent()
                ? topicChat.chat(message, source)
                : super.chat(message, source);
        if (response.sources().isEmpty()) {
            return response.reply().equals(ORIGINAL_UNCERTAIN_REPLY)
                    ? new ChatResponse(uncertainReply, response.sources(), response.retrievalMethod())
                    : response;
        }
        List<String> notices = notices(message, response.sources().getFirst());
        return notices.isEmpty() ? response : new ChatResponse(
                response.reply() + "\n\n提醒：" + String.join("\n提醒：", notices),
                response.sources(),
                response.retrievalMethod());
    }

    /** Without this, "轉系：申請截止日期…" matches a refund record that repeats "申請截止日期". */
    private static final class TopicRetrieval extends HybridRetrievalService {
        private final HybridRetrievalService delegate;
        private final QuestionRules questionRules;

        TopicRetrieval(HybridRetrievalService delegate, QuestionRules questionRules) {
            super(null, null);
            this.delegate = delegate;
            this.questionRules = questionRules;
        }

        @Override
        public SearchResult searchWithMethod(String query, List<FaqEntry> faqs, int limit) {
            List<String> terms = questionRules.pickedTopic(query).map(Scenario.Topic::terms).orElse(List.of());
            List<FaqEntry> onTopic = faqs.stream()
                    .filter(faq -> terms.stream().anyMatch(faq.question()::contains))
                    .toList();
            return delegate.searchWithMethod(query, onTopic.isEmpty() ? faqs : onTopic, limit);
        }
    }

    private List<String> notices(String message, SourceReference topSource) {
        List<String> notices = new ArrayList<>();
        if (questionRules.asksForDeadline(message)) {
            deadlineNotice(topSource.answer()).ifPresent(notices::add);
        }
        if (topSource.links().isEmpty()) {
            notices.add("這筆資料沒有附官方連結，請向承辦單位確認。");
        }
        return notices;
    }

    private Optional<String> deadlineNotice(String answer) {
        LocalDate latest = null;
        Matcher matcher = FULL_DATE.matcher(answer);
        while (matcher.find()) {
            LocalDate date = toDate(matcher);
            if (date != null && (latest == null || date.isAfter(latest))) {
                latest = date;
            }
        }
        if (latest != null) {
            return latest.isBefore(LocalDate.now(clock))
                    ? Optional.of("資料中的日期（%d年%d月%d日）已經過了，請查當學期公告。".formatted(
                            latest.getYear() - 1911, latest.getMonthValue(), latest.getDayOfMonth()))
                    : Optional.empty();
        }
        return Optional.of(MONTH.matcher(answer).find()
                ? "資料中的日期沒有標明年度，請以當學期公告為準。"
                : "資料中查不到確切日期，請查行事曆或當學期公告。");
    }

    private static LocalDate toDate(Matcher matcher) {
        int year = Integer.parseInt(matcher.group(1));
        try {
            return LocalDate.of(year < 1911 ? year + 1911 : year,
                    Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3)));
        } catch (DateTimeException exception) {
            return null;
        }
    }
}
