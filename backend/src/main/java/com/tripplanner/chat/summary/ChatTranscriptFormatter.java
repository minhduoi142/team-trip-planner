package com.tripplanner.chat.summary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Chuyển tin nhắn thành văn bản gọn gửi cho AI (docs/sdd-chat-summary.md 5.3). Thuần, không đụng DB.
 * <pre>
 * Chuyến: … · Điểm đến: …
 * &lt;&lt;&lt;NGU_CANH
 * #1031 [29/11 20:58] Linh: …
 * NGU_CANH&gt;&gt;&gt;
 * &lt;&lt;&lt;CAN_TOM_TAT
 * --- 30/11 ---
 * #1042 [21:05] Linh: … [2 ảnh] [link: tiêu đề]
 * CAN_TOM_TAT&gt;&gt;&gt;
 * </pre>
 * Không gửi id người dùng, email, URL đầy đủ. Nội dung bị xóa các chuỗi phân cách để thành viên không giả được ranh
 * giới, và đi qua {@link SensitiveDataMasker}. Phần cần tóm tắt vượt {@code maxChars} thì bỏ dần tin CŨ NHẤT.
 */
public class ChatTranscriptFormatter {

    /** Một tin đã chuẩn bị từ DB. {@code body} null = tin chỉ có ảnh. {@code linkLabel}: tiêu đề hoặc domain. */
    public record Line(long id, Instant createdAt, String sender, String body, int imageCount, String linkLabel) {
    }

    /** {@code ids}: id các tin trong phần cần tóm tắt (để lọc refs AI trả về). */
    public record Transcript(String text, long fromId, long toId, int count, boolean truncated, Set<Long> ids) {
    }

    static final String CONTEXT_OPEN = "<<<NGU_CANH";
    static final String CONTEXT_CLOSE = "NGU_CANH>>>";
    static final String TARGET_OPEN = "<<<CAN_TOM_TAT";
    static final String TARGET_CLOSE = "CAN_TOM_TAT>>>";
    private static final Pattern DELIMITERS = Pattern.compile("<<<|>>>|NGU_CANH|CAN_TOM_TAT", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}&&[^\\n\\r\\t]]");
    private static final Pattern NEWLINES = Pattern.compile("\\s*\\R\\s*");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter DAY_TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final int MAX_NAME = 40;
    private static final int MAX_LINK = 80;
    private static final int MAX_HEADER = 150;

    private final ZoneId zone;
    private final int maxChars;
    private final int maxBodyChars;

    public ChatTranscriptFormatter(ZoneId zone, int maxChars, int maxBodyChars) {
        this.zone = zone;
        this.maxChars = maxChars;
        this.maxBodyChars = maxBodyChars;
    }

    /** {@code context}, {@code target}: sắp tăng dần theo id; {@code target} không rỗng. */
    public Transcript format(String tripTitle, String destination, List<Line> context, List<Line> target) {
        if (target.isEmpty()) {
            throw new IllegalArgumentException("Không có tin để tóm tắt");
        }
        // Giữ các tin mới nhất trong giới hạn ký tự
        List<Line> kept = new ArrayList<>();
        List<String> rendered = new ArrayList<>();
        int used = 0;
        for (int i = target.size() - 1; i >= 0; i--) {
            Line line = target.get(i);
            String text = render(line, TIME);
            if (!kept.isEmpty() && used + text.length() + 1 > maxChars) {
                break;
            }
            kept.add(line);
            rendered.add(text);
            used += text.length() + 1;
        }
        Collections.reverse(kept);
        Collections.reverse(rendered);
        boolean truncated = kept.size() < target.size();

        StringBuilder out = new StringBuilder();
        out.append("Chuyến: ").append(cut(clean(tripTitle), MAX_HEADER));
        String place = clean(destination);
        if (!place.isEmpty()) {
            out.append(" · Điểm đến: ").append(cut(place, MAX_HEADER));
        }
        out.append('\n');
        if (!context.isEmpty()) {
            out.append(CONTEXT_OPEN).append('\n');
            for (Line line : context) {
                out.append(render(line, DAY_TIME)).append('\n');
            }
            out.append(CONTEXT_CLOSE).append('\n');
        }
        out.append(TARGET_OPEN).append('\n');
        LocalDate lastDay = null;
        Set<Long> ids = new LinkedHashSet<>();
        for (int i = 0; i < kept.size(); i++) {
            LocalDate day = ZonedDateTime.ofInstant(kept.get(i).createdAt(), zone).toLocalDate();
            if (!day.equals(lastDay)) {
                out.append("--- ").append(DAY.format(day)).append(" ---\n");
                lastDay = day;
            }
            out.append(rendered.get(i)).append('\n');
            ids.add(kept.get(i).id());
        }
        out.append(TARGET_CLOSE);
        return new Transcript(out.toString(), kept.getFirst().id(), kept.getLast().id(), kept.size(), truncated,
                Set.copyOf(ids));
    }

    private String render(Line line, DateTimeFormatter timeFormat) {
        StringBuilder s = new StringBuilder();
        s.append('#').append(line.id())
                .append(" [").append(timeFormat.format(ZonedDateTime.ofInstant(line.createdAt(), zone))).append("] ");
        String name = cut(clean(line.sender()), MAX_NAME);
        s.append(name.isEmpty() ? "Không rõ" : name).append(':');
        String body = line.body() == null ? "" : cut(SensitiveDataMasker.mask(clean(line.body())), maxBodyChars);
        if (!body.isEmpty()) {
            s.append(' ').append(body);
        }
        if (line.imageCount() > 0) {
            s.append(" [").append(line.imageCount()).append(" ảnh]");
        }
        String link = cut(clean(line.linkLabel()), MAX_LINK);
        if (!link.isEmpty()) {
            s.append(" [link: ").append(link).append(']');
        }
        return s.toString();
    }

    /** Bỏ ký tự điều khiển + chuỗi phân cách, xuống dòng thành " / ", gộp khoảng trắng. */
    static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = CONTROL.matcher(raw).replaceAll("");
        s = DELIMITERS.matcher(s).replaceAll("");
        s = NEWLINES.matcher(s.strip()).replaceAll(" / ");
        return SPACES.matcher(s).replaceAll(" ").strip();
    }

    /** Cắt còn tối đa {@code max} ký tự + "…", không cắt đôi cặp surrogate (emoji). */
    static String cut(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        int end = max;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end).stripTrailing() + "…";
    }
}
