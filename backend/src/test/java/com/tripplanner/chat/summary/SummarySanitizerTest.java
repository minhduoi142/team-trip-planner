package com.tripplanner.chat.summary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.ai.AiUnavailableException;
import com.tripplanner.chat.summary.SummarySanitizer.Content;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.SummaryItemResponse;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SummarySanitizerTest {

    private static final Set<Long> IDS = Set.of(10L, 11L, 12L, 13L, 14L);
    private final SummarySanitizer sanitizer = new SummarySanitizer(new ObjectMapper());

    @Test
    void keepsOnlyRefsFromTheSentRange() {
        Content c = sanitizer.sanitize("""
                {"overview":"  Nhóm   chốt\\nđi xe khách ","decisions":[
                  {"text":"Đi xe khách 22h","person":null,"refs":[14, 999, 10, 10, "#12", "11"]}],
                 "openQuestions":[{"text":"Ai mang loa?","person":" Mai ","refs":[]}],
                 "actionItems":[],"highlights":[]}""", IDS);

        assertThat(c.overview()).isEqualTo("Nhóm chốt đi xe khách");
        assertThat(c.decisions()).containsExactly(new SummaryItemResponse("Đi xe khách 22h", null, java.util.List.of(10L, 11L, 12L)));
        assertThat(c.openQuestions()).containsExactly(new SummaryItemResponse("Ai mang loa?", "Mai", java.util.List.of()));
        assertThat(c.actionItems()).isEmpty();
    }

    @Test
    void acceptsCodeFenceAndMissingArraysAndDropsEmptyItems() {
        Content c = sanitizer.sanitize("""
                Đây là kết quả:
                ```json
                {"overview":"","decisions":[{"text":"   ","refs":[10]},{"text":"Chốt Đà Lạt","refs":[10]}]}
                ```""", IDS);
        assertThat(c.decisions()).extracting(SummaryItemResponse::text).containsExactly("Chốt Đà Lạt");
        assertThat(c.highlights()).isEmpty();
    }

    @Test
    void capsLengthsAndCounts() {
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            items.append(i == 0 ? "" : ",").append("{\"text\":\"").append("x".repeat(500)).append("\",\"refs\":[10]}");
        }
        Content c = sanitizer.sanitize("{\"overview\":\"o\",\"decisions\":[" + items + "],\"highlights\":["
                + items + "]}", IDS);
        assertThat(c.decisions()).hasSize(8);
        assertThat(c.highlights()).hasSize(6);
        assertThat(c.decisions().getFirst().text()).hasSize(SummarySanitizer.MAX_TEXT + 1).endsWith("…");
    }

    @Test
    void brokenOrEmptyJsonIsUnavailable() {
        assertThatThrownBy(() -> sanitizer.sanitize("không phải json", IDS)).isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> sanitizer.sanitize("{\"overview\": ", IDS)).isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> sanitizer.sanitize("{\"overview\":\"\",\"decisions\":[]}", IDS))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> sanitizer.sanitize(null, IDS)).isInstanceOf(AiUnavailableException.class);
    }
}
