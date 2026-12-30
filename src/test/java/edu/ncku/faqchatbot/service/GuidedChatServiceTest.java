package edu.ncku.faqchatbot.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.ncku.faqchatbot.model.ChatResponse;
import edu.ncku.faqchatbot.model.FaqEntry;
import edu.ncku.faqchatbot.model.Link;
import edu.ncku.faqchatbot.model.RetrievedFaq;
import edu.ncku.faqchatbot.scenario.Scenario;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GuidedChatServiceTest {

    private static final Clock TODAY = Clock.fixed(Instant.parse("2026-12-30T00:00:00Z"), ZoneOffset.UTC);
    private static final List<Link> LINKED = List.of(new Link("公告", "https://example.com/"));

    private final OllamaService ollamaService = mock(OllamaService.class);

    @Test
    void shouldSayWhenTheDeadlineIsNotOnFile() {
        assertThat(ask("轉系什麼時候截止？", "請參考行事曆。", LINKED)).contains("查不到確切日期");
    }

    @Test
    void shouldSayWhenTheDeadlineHasPassed() {
        assertThat(ask("轉系什麼時候截止？", "受理至115年3月27日。", LINKED)).contains("115年3月27日", "已經過了");
    }

    @Test
    void shouldSayWhenTheDateHasNoYear() {
        assertThat(ask("轉系什麼時候截止？", "至1月20日止。", LINKED)).contains("沒有標明年度");
    }

    @Test
    void shouldAddNothingWhenTheDeadlineIsStillAhead() {
        assertThat(ask("轉系什麼時候截止？", "受理至116年3月27日。", LINKED)).isEqualTo("模型回答");
    }

    @Test
    void shouldAddNothingToOtherQuestions() {
        assertThat(ask("轉系要準備哪些資料？", "請參考行事曆。", LINKED)).isEqualTo("模型回答");
    }

    @Test
    void shouldSayWhenTheRecordHasNoOfficialLink() {
        assertThat(ask("轉系要準備哪些資料？", "成績單。", null)).contains("沒有附官方連結");
    }

    @Test
    void shouldSearchOnlyThePickedTopic() {
        FaqEntry transfer = new FaqEntry("REG-Q5", "註冊組", "轉系於每年何時辦理？", "請參考行事曆。", List.of("轉系"), LINKED);
        FaqEntry refund = new FaqEntry("REG-Q16", "註冊組", "休退學可以退費嗎？", "退費申請截止日期請參考行事曆。",
                List.of("退費", "申請截止日期"), LINKED);
        FaqRepository repository = mock(FaqRepository.class);
        when(repository.findBySource("註冊組")).thenReturn(List.of(refund, transfer));
        when(ollamaService.generate(any())).thenReturn("模型回答");
        EmbeddingRetrievalService noEmbedding = mock(EmbeddingRetrievalService.class);
        GuidedChatService service = service(repository, new HybridRetrievalService(new BM25Service(), noEmbedding));

        assertThat(service.chat("轉系：申請截止日期是什麼時候？", "註冊組").sources())
                .extracting(source -> source.id()).containsExactly("REG-Q5");
    }

    @Test
    void shouldHoldPolicyQuestionsWhicheverOfficeIsPicked() {
        ChatResponse response = service("成績單。", LINKED).chat("我有雙主修資格，可以同時申請校學士嗎？", "註冊組");

        assertThat(response.retrievalMethod()).isEqualTo("ManualReview");
        assertThat(response.reply()).contains("人工確認");
        assertThat(response.sources()).isEmpty();
        verify(ollamaService, never()).generate(anyString());
    }

    private String ask(String question, String faqAnswer, List<Link> links) {
        return service(faqAnswer, links).chat(question, "註冊組").reply();
    }

    private GuidedChatService service(String faqAnswer, List<Link> links) {
        FaqEntry faq = new FaqEntry("REG-Q5", "註冊組", "轉系於每年何時辦理？", faqAnswer, List.of("轉系"), links);
        FaqRepository repository = mock(FaqRepository.class);
        when(repository.findBySource("註冊組")).thenReturn(List.of(faq));
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        when(retrieval.searchWithMethod(anyString(), any(), anyInt())).thenReturn(
                new HybridRetrievalService.SearchResult(List.of(new RetrievedFaq(faq, 9.0d)), "BM25"));
        when(ollamaService.generate(any())).thenReturn("模型回答");
        return service(repository, retrieval);
    }

    private GuidedChatService service(FaqRepository repository, HybridRetrievalService retrieval) {
        return new GuidedChatService(repository, retrieval, new FaqRelevanceGate(), mock(QueryRewriteService.class),
                mock(PromptService.class), ollamaService, null, "", false, 12,
                DepartmentRouterTest.campusRules(), Scenario.load(new ObjectMapper(), "campus"), TODAY);
    }
}
