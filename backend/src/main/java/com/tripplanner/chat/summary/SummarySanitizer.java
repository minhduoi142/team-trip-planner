package com.tripplanner.chat.summary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.ai.AiUnavailableException;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.SummaryItemResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Làm sạch JSON AI trả về (docs/sdd-chat-summary.md 5.5). KHÔNG tin output của AI: cắt độ dài, bỏ ký tự điều khiển,
 * refs chỉ giữ id thuộc đoạn đã gửi, giới hạn số dòng. JSON hỏng hoặc rỗng hoàn toàn → {@link AiUnavailableException}.
 */
public class SummarySanitizer {

    /** Nội dung đã sạch; service ghép thêm phần metadata thành response. */
    public record Content(String overview, List<SummaryItemResponse> decisions, List<SummaryItemResponse> openQuestions,
                          List<SummaryItemResponse> actionItems, List<SummaryItemResponse> highlights) {

        boolean isEmpty() {
            return overview.isEmpty() && decisions.isEmpty() && openQuestions.isEmpty() && actionItems.isEmpty()
                    && highlights.isEmpty();
        }
    }

    static final int MAX_TEXT = 300;
    static final int MAX_PERSON = 60;
    static final int MAX_OVERVIEW = 400;
    static final int MAX_REFS = 3;
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private final ObjectMapper objectMapper;

    public SummarySanitizer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Content sanitize(String raw, Set<Long> allowedIds) {
        JsonNode root = parse(raw);
        Content content = new Content(
                text(root.path("overview"), MAX_OVERVIEW),
                items(root.path("decisions"), 8, allowedIds),
                items(root.path("openQuestions"), 6, allowedIds),
                items(root.path("actionItems"), 8, allowedIds),
                items(root.path("highlights"), 6, allowedIds));
        if (content.isEmpty()) {
            throw new AiUnavailableException("AI trả bản tóm tắt rỗng", false);
        }
        return content;
    }

    /** Model đôi khi bọc JSON trong ```json … ```: lấy từ '{' đầu tiên tới '}' cuối cùng. */
    private JsonNode parse(String raw) {
        if (raw == null) {
            throw new AiUnavailableException("AI không trả JSON", false);
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new AiUnavailableException("AI không trả JSON", false);
        }
        try {
            JsonNode root = objectMapper.readTree(raw.substring(start, end + 1));
            if (root == null || !root.isObject()) {
                throw new AiUnavailableException("AI trả JSON không phải object", false);
            }
            return root;
        } catch (IOException e) {
            throw new AiUnavailableException("AI trả JSON hỏng", false, e);
        }
    }

    private static List<SummaryItemResponse> items(JsonNode array, int max, Set<Long> allowedIds) {
        List<SummaryItemResponse> out = new ArrayList<>();
        if (!array.isArray()) {
            return out;
        }
        for (JsonNode node : array) {
            if (out.size() >= max) {
                break;
            }
            String text = node.isTextual() ? text(node, MAX_TEXT) : text(node.path("text"), MAX_TEXT);
            if (text.isEmpty()) {
                continue;
            }
            String person = text(node.path("person"), MAX_PERSON);
            out.add(new SummaryItemResponse(text, person.isEmpty() ? null : person, refs(node.path("refs"), allowedIds)));
        }
        return List.copyOf(out);
    }

    /** Nhận số hoặc chuỗi dạng "1042" / "#1042"; chỉ giữ id thuộc đoạn đã gửi, bỏ trùng, tối đa 3, tăng dần. */
    private static List<Long> refs(JsonNode array, Set<Long> allowedIds) {
        Set<Long> out = new LinkedHashSet<>();
        if (array.isArray()) {
            for (JsonNode ref : array) {
                Long id = null;
                if (ref.isIntegralNumber()) {
                    id = ref.asLong();
                } else if (ref.isTextual()) {
                    var m = DIGITS.matcher(ref.asText());
                    if (m.find() && m.group().length() < 19) {
                        id = Long.parseLong(m.group());
                    }
                }
                if (id != null && allowedIds.contains(id)) {
                    out.add(id);
                }
            }
        }
        return out.stream().sorted().limit(MAX_REFS).toList();
    }

    private static String text(JsonNode node, int max) {
        if (!node.isTextual()) {
            return "";
        }
        String s = CONTROL.matcher(node.asText()).replaceAll(" ");
        s = SPACES.matcher(s).replaceAll(" ").strip();
        return ChatTranscriptFormatter.cut(s, max);
    }
}
