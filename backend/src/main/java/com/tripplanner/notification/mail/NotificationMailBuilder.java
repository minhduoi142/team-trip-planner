package com.tripplanner.notification.mail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.config.AppProperties;
import com.tripplanner.notification.NotificationCategory;
import com.tripplanner.notification.NotificationChannel;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.UnsubscribeTokens;
import com.tripplanner.notification.UnsubscribeTokens.Scope;
import com.tripplanner.notification.mail.DigestItemFormatter.DigestItem;
import com.tripplanner.notification.mail.MailRenderer.FooterLink;
import com.tripplanner.notification.mail.MailRenderer.Layout;
import com.tripplanner.notification.mail.MailRenderer.Rendered;
import com.tripplanner.share.CoverImageRenderer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Dựng email hoàn chỉnh (tiêu đề, HTML, text, header List-Unsubscribe) cho từng loại thư. */
@Component
public class NotificationMailBuilder {

    public static final int VERIFY_HOURS = 24;

    private final MailRenderer renderer;
    private final UnsubscribeTokens unsubscribeTokens;
    private final ObjectMapper objectMapper;
    private final String frontendUrl;
    private final String publicBaseUrl;

    public NotificationMailBuilder(MailRenderer renderer, UnsubscribeTokens unsubscribeTokens, ObjectMapper objectMapper,
                                   AppProperties properties) {
        this.renderer = renderer;
        this.unsubscribeTokens = unsubscribeTokens;
        this.objectMapper = objectMapper;
        this.frontendUrl = stripSlash(properties.frontendUrl());
        this.publicBaseUrl = stripSlash(properties.publicBaseUrl());
    }

    /** 1 dòng thông báo trong nhóm gửi. */
    public record GroupRow(NotificationType type, Long tripId, String payload) {

        public GroupRow(NotificationType type, String payload) {
            this(type, null, payload);
        }
    }

    /**
     * Một nhóm sẽ thành 1 email: (người nhận, chuyến) cho email tóm tắt; (người nhận) cho bản tin sáng, khi đó
     * {@code tripId}/{@code tripTitle} null và mỗi dòng mang {@code tripId} riêng. {@code rows} theo thứ tự xảy ra.
     */
    public record GroupMail(long userId, String to, Long tripId, String tripTitle, NotificationChannel channel,
                            List<GroupRow> rows) {
    }

    public record DigestSection(String title, List<DigestItem> items) {
    }

    // ---------------------------------------------------------------- thư giao dịch (không qua outbox)

    public OutgoingEmail verifyEmail(String to, String displayName, String rawToken) {
        String link = frontendUrl + "/verify-email?token=" + rawToken;
        Rendered rendered = renderer.render("verify-email",
                Map.of("displayName", displayName, "email", to, "link", link, "hours", VERIFY_HOURS),
                new Layout("Bấm để xác minh email nhận thông báo",
                        "Bạn nhận email này vì địa chỉ này vừa được nhập trong Trip Planner.", List.of()));
        return new OutgoingEmail(to, "Xác minh email nhận thông báo – Trip Planner", rendered.html(),
                rendered.text(), Map.of());
    }

    public OutgoingEmail testEmail(long userId, String to, String displayName) {
        Rendered rendered = renderer.render("test", Map.of("displayName", displayName),
                new Layout("Email thử từ Trip Planner", null,
                        List.of(new FooterLink("Tắt mọi email", unsubscribePage(userId, Scope.all())))));
        return new OutgoingEmail(to, "Gửi thử thành công – Trip Planner", rendered.html(), rendered.text(),
                listUnsubscribe(userId, Scope.all()));
    }

    // ---------------------------------------------------------------- thư thông báo (dispatcher)

    public OutgoingEmail group(GroupMail mail) {
        if (mail.rows().isEmpty()) {
            throw new IllegalArgumentException("Nhóm gửi rỗng");
        }
        if (mail.channel() == NotificationChannel.DAILY) {
            return daily(mail);
        }
        Set<NotificationCategory> categories = EnumSet.noneOf(NotificationCategory.class);
        mail.rows().forEach(row -> categories.add(row.type().category()));

        Scope headerScope = categories.size() == 1 ? Scope.category(categories.iterator().next())
                : mail.tripId() != null ? Scope.trip(mail.tripId()) : Scope.all();
        Layout layout = new Layout(null,
                mail.tripTitle() == null ? null
                        : "Bạn nhận email này vì là thành viên chuyến “" + mail.tripTitle() + "” trên Trip Planner.",
                footerLinks(mail.userId(), mail.tripId(), categories));

        Content content = digest(mail);
        Rendered rendered = renderer.render(content.template(), content.variables(),
                new Layout(content.preheader(), layout.footerNote(), layout.links()));
        return new OutgoingEmail(mail.to(), content.subject(), rendered.html(), rendered.text(),
                listUnsubscribe(mail.userId(), headerScope));
    }

    private record Content(String template, String subject, String preheader, Map<String, Object> variables) {
    }

    private Content digest(GroupMail mail) {
        Map<String, List<DigestItem>> bySection = new LinkedHashMap<>();
        boolean hasExpense = false;
        boolean onlyRemoved = true;
        for (GroupRow row : mail.rows()) {
            NotificationCategory category = row.type().category();
            hasExpense |= category == NotificationCategory.EXPENSE;
            onlyRemoved &= row.type() == NotificationType.YOU_WERE_REMOVED;
            String section = category == NotificationCategory.EXPENSE ? "Chi tiêu" : "Thành viên";
            bySection.computeIfAbsent(section, k -> new ArrayList<>())
                    .add(DigestItemFormatter.format(row.type(), parse(row.payload())));
        }
        List<DigestSection> sections = bySection.entrySet().stream()
                .map(e -> new DigestSection(e.getKey(), List.copyOf(e.getValue())))
                .toList();

        int count = mail.rows().size();
        String title = mail.tripTitle() == null ? "Chuyến đi" : mail.tripTitle();
        GroupRow first = mail.rows().get(0);
        String summary = count == 1 ? DigestItemFormatter.singleSubject(first.type(), parse(first.payload()))
                : count + " cập nhật mới";

        Map<String, Object> vars = new HashMap<>();
        vars.put("tripTitle", title);
        vars.put("heading", count == 1 ? "Có 1 cập nhật mới" : "Có " + count + " cập nhật mới trong chuyến đi");
        vars.put("sections", sections);
        boolean button = mail.tripId() != null && !onlyRemoved;
        vars.put("buttonUrl", button ? tripUrl(mail.tripId(), hasExpense ? "expenses" : "overview") : null);
        vars.put("buttonLabel", hasExpense ? "Xem chi tiêu" : "Mở chuyến đi");
        return new Content("digest", "[" + title + "] " + summary, summary, vars);
    }

    // ---------------------------------------------------------------- bản tin sáng (docs/sdd-pwa-push.md §5.6)

    /** 1 khối của bản tin: 1 chuyến. {@code order}: khối gấp hơn đứng trước. */
    private record Section(NotificationType type, long tripId, int order, String subject, Rendered body) {
    }

    private OutgoingEmail daily(GroupMail mail) {
        // Mỗi (chuyến, type) lấy dòng mới nhất (lỡ 2 lần chạy dồn lại)
        Map<String, GroupRow> latest = new LinkedHashMap<>();
        for (GroupRow row : mail.rows()) {
            latest.put(row.tripId() + ":" + (row.type() == NotificationType.COUNTDOWN ? "C" : "R"), row);
        }
        List<Section> sections = new ArrayList<>();
        for (GroupRow row : latest.values()) {
            sections.add(row.type() == NotificationType.COUNTDOWN ? countdownSection(mail.userId(), row)
                    : reminderSection(mail.userId(), row));
        }
        sections.sort(java.util.Comparator.comparingInt(Section::order).thenComparingLong(Section::tripId));
        // Khối đầu mới có ảnh bìa tràn viền; các khối sau render lại ở dạng gọn
        List<Rendered> bodies = new ArrayList<>();
        for (int i = 0; i < sections.size(); i++) {
            bodies.add(i == 0 ? sections.get(i).body() : compact(mail.userId(), latest, sections.get(i)));
        }

        Set<NotificationCategory> categories = EnumSet.noneOf(NotificationCategory.class);
        sections.forEach(section -> categories.add(section.type().category()));
        List<FooterLink> links = new ArrayList<>();
        if (categories.contains(NotificationCategory.COUNTDOWN)) {
            links.add(new FooterLink("Chỉ nhận email đếm ngược vào các mốc 7-3-1-0",
                    frontendUrl + "/trips?profile=notifications"));
            links.add(new FooterLink("Tắt email đếm ngược",
                    unsubscribePage(mail.userId(), Scope.category(NotificationCategory.COUNTDOWN))));
        }
        if (categories.contains(NotificationCategory.PLANNING)) {
            links.add(new FooterLink("Tắt nhắc chốt ngày",
                    unsubscribePage(mail.userId(), Scope.category(NotificationCategory.PLANNING))));
        }
        links.add(new FooterLink("Tắt mọi email", unsubscribePage(mail.userId(), Scope.all())));

        Section first = sections.get(0);
        String subject = dailySubject(sections);
        Map<String, Object> vars = new HashMap<>();
        vars.put("sections", bodies);
        Rendered rendered = renderer.render("daily", vars, new Layout(subject,
                "Bạn nhận bản tin này vì là thành viên các chuyến đi trên Trip Planner.", links));
        return new OutgoingEmail(mail.to(), subject, rendered.html(), rendered.text(),
                listUnsubscribe(mail.userId(), Scope.category(first.type().category())));
    }

    /** Tiêu đề lấy khối gấp nhất, kèm số chuyến còn lại. */
    static String dailySubject(List<Section> sections) {
        Section first = sections.get(0);
        long reminders = sections.stream().filter(s -> s.type() != NotificationType.COUNTDOWN).count();
        long otherCountdowns = sections.stream().skip(1).filter(s -> s.type() == NotificationType.COUNTDOWN).count();
        StringBuilder subject = new StringBuilder(first.subject());
        if (first.type() == NotificationType.COUNTDOWN) {
            if (otherCountdowns > 0) {
                subject.append(" · +").append(otherCountdowns).append(" chuyến khác");
            }
            if (reminders > 0) {
                subject.append(" · ").append(reminders).append(" chuyến chưa chốt ngày");
            }
        } else if (reminders > 1) {
            subject.append(" · +").append(reminders - 1).append(" chuyến khác");
        }
        return subject.toString();
    }

    private Section countdownSection(long userId, GroupRow row) {
        JsonNode p = parse(row.payload());
        Content content = countdown(userId, row.tripId(), p, false);
        return new Section(row.type(), row.tripId() == null ? 0 : row.tripId(), p.path("daysLeft").asInt(),
                content.subject(),
                renderer.renderBody(content.template(), content.variables()));
    }

    private Section reminderSection(long userId, GroupRow row) {
        JsonNode p = parse(row.payload());
        String kind = p.path("kind").asText("");
        // Sau các chuyến đã chốt; việc Trưởng nhóm cần làm (chốt / cập nhật khoảng ngày) đứng trước
        int order = 10_000 + switch (kind) {
            case "READY" -> 0;
            case "FINAL", "NO_RANGE" -> 1;
            case "NOT_RESPONDED" -> 2;
            default -> 3;
        };
        Map<String, Object> vars = new HashMap<>();
        vars.put("tripTitle", p.path("tripTitle").asText("Chuyến đi"));
        vars.put("headline", p.path("pushTitle").asText(""));
        vars.put("message", p.path("pushBody").asText(""));
        vars.put("bestText", textOrNull(p, "bestText"));
        vars.put("buttonLabel", p.path("buttonLabel").asText("Mở lịch rảnh"));
        vars.put("buttonUrl", row.tripId() == null ? null : tripUrl(row.tripId(), "availability"));
        vars.put("muteUrl", row.tripId() == null ? null : unsubscribePage(userId, Scope.trip(row.tripId())));
        return new Section(row.type(), row.tripId() == null ? 0 : row.tripId(), order,
                p.path("pushTitle").asText("Chuyến đi chưa chốt ngày"), renderer.renderBody("reminder", vars));
    }

    private Rendered compact(long userId, Map<String, GroupRow> latest, Section section) {
        if (section.type() != NotificationType.COUNTDOWN) {
            return section.body();
        }
        GroupRow row = latest.get(section.tripId() + ":C");
        Content content = countdown(userId, row.tripId(), parse(row.payload()), true);
        return renderer.renderBody(content.template(), content.variables());
    }

    private Content countdown(long userId, Long tripId, JsonNode p, boolean compact) {
        int daysLeft = p.path("daysLeft").asInt();
        String title = p.path("tripTitle").asText("Chuyến đi");
        String destination = p.hasNonNull("destination") && !p.path("destination").asText().isBlank()
                ? p.path("destination").asText() : null;
        String place = destination != null ? destination : title;
        String headline = switch (daysLeft) {
            case 0 -> "Hôm nay khởi hành: " + place + " 🎒";
            case 1 -> "Mai đi " + place + " rồi! Kiểm tra lần cuối";
            case 3 -> "Còn 3 ngày – chuẩn bị hành lý cho " + place + " nhé";
            default -> "Còn " + daysLeft + " ngày nữa là tới " + place + "!";
        };
        String dateRange = dateRange(p);

        Map<String, Object> vars = new HashMap<>();
        vars.put("tripTitle", title);
        vars.put("headline", headline);
        vars.put("daysLeft", daysLeft);
        vars.put("dateRange", dateRange);
        vars.put("destination", destination);
        vars.put("compact", compact);
        vars.put("hint", daysLeft > 3 ? textOrNull(p, "hint") : null);
        vars.put("buttonUrl", tripId == null ? null : tripUrl(tripId, "itinerary"));
        vars.put("checklistUrl", tripId == null ? null : tripUrl(tripId, "checklist") + "&view=shared");
        vars.put("packingUrl", tripId == null ? null : tripUrl(tripId, "checklist") + "&view=mine");
        vars.put("muteUrl", tripId == null ? null : unsubscribePage(userId, Scope.trip(tripId)));
        putCover(vars, p.path("coverImageUrl").asText(null), tripId);
        putDay1(vars, p.path("day1"));
        putWeather(vars, p.path("weather"), destination);
        putChecklist(vars, p);
        return new Content("countdown", headline, dateRange, vars);
    }

    /** Mục lịch trình ngày 1 trong email. {@code time} có thể null. */
    public record ItineraryLine(String time, String title, String location) {
    }

    public record ChecklistLine(String itemName, int quantity) {
    }

    /**
     * 1 ngày trong khối "Thời tiết dự kiến": {@code summary} vd "☀️ Ngày 1 · T6 05/12 · 18–24°C · 💧 30%";
     * {@code place} chỉ có khi khác điểm đến của chuyến; {@code advice} null nếu không có gợi ý.
     */
    public record WeatherLine(String summary, String place, String advice) {
    }

    private static void putWeather(Map<String, Object> vars, JsonNode weather, String destination) {
        List<WeatherLine> lines = new ArrayList<>();
        weather.forEach(day -> {
            List<String> parts = new ArrayList<>();
            parts.add(day.path("emoji").asText("") + " Ngày " + day.path("dayIndex").asInt());
            String date = textOrNull(day, "date");
            if (date != null) {
                parts.add(MailFormat.INSTANCE.weekdayShortDate(LocalDate.parse(date)));
            }
            parts.add(day.path("label").asText(""));
            if (day.path("tempMin").isNumber() && day.path("tempMax").isNumber()) {
                parts.add(Math.round(day.path("tempMin").asDouble()) + "–" + Math.round(day.path("tempMax").asDouble())
                        + "°C");
            }
            if (day.path("precipProbability").isNumber()) {
                parts.add("💧 " + day.path("precipProbability").asInt() + "%");
            }
            String place = textOrNull(day, "placeName");
            List<String> advice = new ArrayList<>();
            day.path("advice").forEach(a -> advice.add(a.asText()));
            lines.add(new WeatherLine(String.join(" · ", parts),
                    place == null || place.equals(destination) ? null : place,
                    advice.isEmpty() ? null : String.join(" · ", advice)));
        });
        vars.put("weatherDays", lines);
    }

    /** Ảnh bìa http(s) → ảnh thật; preset → dải màu gradient như FE (CoverImageRenderer ↔ lib/covers.ts). */
    private static void putCover(Map<String, Object> vars, String cover, Long tripId) {
        boolean image = cover != null && (cover.startsWith("https://") || cover.startsWith("http://"));
        vars.put("coverImageUrl", image ? cover : null);
        List<String> colors = CoverImageRenderer.presetHexColors(image ? null : cover, tripId == null ? 0 : tripId);
        vars.put("coverColor", colors.get(0));
        vars.put("coverGradient", "linear-gradient(135deg, " + String.join(", ", colors) + ")");
    }

    private static void putDay1(Map<String, Object> vars, JsonNode day1) {
        List<ItineraryLine> items = new ArrayList<>();
        day1.path("items").forEach(item -> items.add(new ItineraryLine(textOrNull(item, "time"),
                item.path("title").asText(""), textOrNull(item, "location"))));
        List<DressColorStyles.Style> colors = new ArrayList<>();
        day1.path("dressColors").forEach(key -> colors.add(DressColorStyles.of(key.asText())));
        String theme = textOrNull(day1, "dressTheme");
        String note = textOrNull(day1, "dressNote");
        vars.put("day1Items", items);
        vars.put("day1More", day1.path("moreItems").asInt(0));
        vars.put("dressTheme", theme);
        vars.put("dressNote", note);
        vars.put("dressColors", colors);
        vars.put("hasDress", theme != null || note != null || !colors.isEmpty());
    }

    private static void putChecklist(Map<String, Object> vars, JsonNode p) {
        List<ChecklistLine> lines = new ArrayList<>();
        p.path("myChecklist").forEach(item -> lines.add(
                new ChecklistLine(item.path("itemName").asText(""), item.path("quantity").asInt(1))));
        vars.put("myChecklist", lines);
        vars.put("myChecklistMore", p.path("myChecklistMore").asInt(0));
        List<ChecklistLine> packing = new ArrayList<>();
        p.path("myPacking").forEach(item -> packing.add(
                new ChecklistLine(item.path("itemName").asText(""), item.path("quantity").asInt(1))));
        int packingMore = p.path("myPackingMore").asInt(0);
        vars.put("myPacking", packing);
        vars.put("myPackingMore", packingMore);
        vars.put("myPackingTotal", packing.size() + packingMore);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() || value.asText().isBlank() ? null : value.asText();
    }

    // ---------------------------------------------------------------- helpers

    private List<FooterLink> footerLinks(long userId, Long tripId, Set<NotificationCategory> categories) {
        List<FooterLink> links = new ArrayList<>();
        if (categories.size() == 1) {
            links.add(new FooterLink("Tắt loại thông báo này",
                    unsubscribePage(userId, Scope.category(categories.iterator().next()))));
        }
        if (tripId != null) {
            links.add(new FooterLink("Tắt email của chuyến này", unsubscribePage(userId, Scope.trip(tripId))));
        }
        links.add(new FooterLink("Tắt mọi email", unsubscribePage(userId, Scope.all())));
        return links;
    }

    private String unsubscribePage(long userId, Scope scope) {
        return frontendUrl + "/unsubscribe?token=" + unsubscribeTokens.sign(userId, scope);
    }

    /** RFC 8058: Gmail/Outlook hiện nút "Huỷ đăng ký" và POST tới URL này. */
    private Map<String, String> listUnsubscribe(long userId, Scope scope) {
        String url = publicBaseUrl + "/api/v1/notifications/unsubscribe/one-click?token="
                + unsubscribeTokens.sign(userId, scope);
        return Map.of("List-Unsubscribe", "<" + url + ">", "List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
    }

    private String tripUrl(long tripId, String tab) {
        return frontendUrl + "/trips/" + tripId + "?tab=" + tab;
    }

    private static String dateRange(JsonNode p) {
        MailFormat fmt = MailFormat.INSTANCE;
        if (!p.hasNonNull("startDate")) {
            return "";
        }
        LocalDate start = LocalDate.parse(p.path("startDate").asText());
        if (!p.hasNonNull("endDate")) {
            return fmt.date(start);
        }
        LocalDate end = LocalDate.parse(p.path("endDate").asText());
        return end.equals(start) ? fmt.date(start) : fmt.date(start) + " – " + fmt.shortDate(end);
    }

    private JsonNode parse(String payload) {
        try {
            return objectMapper.readTree(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Payload thông báo không phải JSON hợp lệ", e);
        }
    }

    private static String stripSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
