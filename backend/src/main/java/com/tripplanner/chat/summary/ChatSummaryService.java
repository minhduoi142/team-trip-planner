package com.tripplanner.chat.summary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripplanner.ai.AiBlockedException;
import com.tripplanner.ai.AiGateway;
import com.tripplanner.ai.AiRequest;
import com.tripplanner.ai.AiResult;
import com.tripplanner.ai.AiUnavailableException;
import com.tripplanner.ai.AiUsageLimiter;
import com.tripplanner.chat.TripMessage;
import com.tripplanner.chat.TripMessageRepository;
import com.tripplanner.chat.link.LinkPreview;
import com.tripplanner.chat.link.LinkPreviewService;
import com.tripplanner.chat.summary.ChatTranscriptFormatter.Line;
import com.tripplanner.chat.summary.ChatTranscriptFormatter.Transcript;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatAiSettingsResponse;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryResponse;
import com.tripplanner.chat.summary.dto.ChatSummaryDtos.ChatSummaryScope;
import com.tripplanner.common.BusinessException;
import com.tripplanner.common.ErrorCode;
import com.tripplanner.config.AppProperties;
import com.tripplanner.trip.Trip;
import com.tripplanner.trip.TripAccessService;
import com.tripplanner.trip.TripRole;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tóm tắt chat bằng AI (docs/sdd-chat-summary.md). Đọc DB trong 1 transaction ngắn rồi mới gọi AI (không giữ kết
 * nối DB lúc chờ mạng). Mỗi đoạn tin chỉ gọi AI 1 lần trong 60 phút (cache dùng chung cho cả chuyến). Không lưu bản
 * tóm tắt, không ghi nội dung chat vào log.
 */
@Slf4j
@Service
public class ChatSummaryService {

    static final String PURPOSE = "chat-summary";

    private final TripAccessService accessService;
    private final TripMessageRepository messageRepository;
    private final LinkPreviewService linkPreviews;
    private final AiGateway aiGateway;
    private final SummaryCache cache;
    private final Clock clock;
    private final AppProperties.Ai config;
    private final TransactionTemplate readOnlyTx;
    private final ChatTranscriptFormatter formatter;
    private final SummarySanitizer sanitizer;
    private final AiUsageLimiter limiter;

    public ChatSummaryService(TripAccessService accessService, TripMessageRepository messageRepository,
                              LinkPreviewService linkPreviews, AiGateway aiGateway, SummaryCache cache,
                              ObjectMapper objectMapper, AppProperties properties, Clock clock,
                              PlatformTransactionManager transactionManager) {
        this.accessService = accessService;
        this.messageRepository = messageRepository;
        this.linkPreviews = linkPreviews;
        this.aiGateway = aiGateway;
        this.cache = cache;
        this.clock = clock;
        this.config = properties.ai();
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
        AppProperties.AiSummary summary = config.summary();
        this.formatter = new ChatTranscriptFormatter(clock.getZone(), summary.maxChars(), summary.maxBodyChars());
        this.sanitizer = new SummarySanitizer(objectMapper);
        this.limiter = new AiUsageLimiter(clock, summary.userPerHour(), summary.tripPerDay(), config.dailyLimit());
    }

    // ---------------------------------------------------------------- bật / tắt

    @Transactional(readOnly = true)
    public ChatAiSettingsResponse settings(Long tripId, Long userId) {
        Trip trip = accessService.require(tripId, userId, TripRole.VIEWER).getTrip();
        return settingsOf(trip);
    }

    @Transactional
    public ChatAiSettingsResponse update(Long tripId, Long userId, boolean enabled) {
        Trip trip = accessService.require(tripId, userId, TripRole.OWNER).getTrip();
        if (enabled && !config.isAvailable()) {
            throw new BusinessException(ErrorCode.AI_DISABLED);
        }
        trip.setChatAiEnabled(enabled);
        if (!enabled) {
            cache.invalidateTripAfterCommit(tripId);
        }
        return settingsOf(trip);
    }

    private ChatAiSettingsResponse settingsOf(Trip trip) {
        boolean available = config.isAvailable();
        List<String> providers = available
                ? config.configuredProviders().stream().map(AppProperties.AiProvider::label).toList()
                : List.of();
        return new ChatAiSettingsResponse(available, trip.isChatAiEnabled(), providers);
    }

    // ---------------------------------------------------------------- tóm tắt

    public ChatSummaryResponse summarize(Long tripId, Long userId, ChatSummaryScope scope) {
        Transcript transcript = readOnlyTx.execute(status -> prepare(tripId, userId, scope));
        String key = SummaryCache.key(tripId, transcript.fromId(), transcript.toId());
        ChatSummaryResponse response = cache.get(tripId, key, () -> generate(tripId, userId, scope, transcript));
        return response.withMeta(scope, response.cached());
    }

    private Transcript prepare(Long tripId, Long userId, ChatSummaryScope scope) {
        Trip trip = accessService.require(tripId, userId, TripRole.VIEWER).getTrip();
        if (!config.isAvailable()) {
            throw new BusinessException(ErrorCode.AI_DISABLED);
        }
        if (!trip.isChatAiEnabled()) {
            throw new BusinessException(ErrorCode.CHAT_AI_NOT_ENABLED);
        }
        AppProperties.AiSummary summary = config.summary();
        PageRequest page = PageRequest.of(0, summary.maxMessages());
        List<TripMessage> newestFirst = scope == ChatSummaryScope.UNREAD
                ? messageRepository.findLiveAfterDesc(tripId, messageRepository.findLastReadId(tripId, userId), page)
                : messageRepository.findLiveSinceDesc(tripId, Instant.now(clock).minus(Duration.ofHours(24)), page);
        if (newestFirst.size() < summary.minMessages()) {
            throw new BusinessException(ErrorCode.NOTHING_TO_SUMMARIZE,
                    scope == ChatSummaryScope.UNREAD
                            ? "Chưa đủ tin chưa đọc để tóm tắt (cần ít nhất " + summary.minMessages() + " tin)"
                            : "24 giờ qua chưa đủ tin để tóm tắt (cần ít nhất " + summary.minMessages() + " tin)");
        }
        List<TripMessage> target = new ArrayList<>(newestFirst);
        Collections.reverse(target);
        List<TripMessage> context = new ArrayList<>(summary.contextMessages() <= 0 ? List.of()
                : messageRepository.findLiveBeforeDesc(tripId, target.getFirst().getId(),
                        PageRequest.of(0, summary.contextMessages())));
        Collections.reverse(context);

        Map<String, LinkPreview> previews = linkPreviews.load(
                java.util.stream.Stream.concat(context.stream(), target.stream())
                        .map(TripMessage::getLinkUrlHash).filter(Objects::nonNull).distinct().toList());
        return formatter.format(trip.getTitle(), trip.getDestination(),
                context.stream().map(m -> line(m, previews)).toList(),
                target.stream().map(m -> line(m, previews)).toList());
    }

    private static Line line(TripMessage m, Map<String, LinkPreview> previews) {
        String sender = m.getSender() == null ? "Người dùng đã xóa" : m.getSender().getDisplayName();
        String link = null;
        if (m.getLinkUrlHash() != null) {
            LinkPreview p = previews.get(m.getLinkUrlHash());
            if (p != null) {
                link = p.getTitle() != null && !p.getTitle().isBlank() ? p.getTitle() : domain(p.getUrl());
            }
        }
        return new Line(m.getId(), m.getCreatedAt(), sender, m.getBody(), m.getImages().size(), link);
    }

    private static String domain(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? null : host.startsWith("www.") ? host.substring(4) : host;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private ChatSummaryResponse generate(Long tripId, Long userId, ChatSummaryScope scope, Transcript transcript) {
        switch (limiter.tryAcquire(userId, tripId)) {
            case USER_LIMIT -> throw new BusinessException(ErrorCode.AI_RATE_LIMITED,
                    "Bạn đã tóm tắt " + config.summary().userPerHour() + " lần trong 1 giờ qua, thử lại sau ít phút");
            case TRIP_LIMIT -> throw new BusinessException(ErrorCode.AI_RATE_LIMITED,
                    "Chuyến này đã tóm tắt nhiều lần hôm nay, mai thử lại nhé");
            case DAILY_LIMIT -> throw new BusinessException(ErrorCode.AI_RATE_LIMITED,
                    "Hôm nay hệ thống đã hết lượt AI miễn phí, mai thử lại nhé");
            case OK -> {
                // tiếp tục
            }
        }
        long started = System.nanoTime();
        AiResult result;
        try {
            result = aiGateway.generateJson(new AiRequest(PURPOSE, SummaryPrompt.SYSTEM, transcript.text(),
                    SummaryPrompt.SCHEMA_NAME, SummaryPrompt.SCHEMA, config.summary().maxOutputTokens()));
        } catch (AiBlockedException e) {
            log.warn("ai purpose={} trip={} bị chặn nội dung", PURPOSE, tripId);
            throw new BusinessException(ErrorCode.AI_BLOCKED);
        } catch (AiUnavailableException e) {
            log.warn("ai purpose={} trip={} lỗi: {}", PURPOSE, tripId, e.getMessage());
            throw new BusinessException(ErrorCode.AI_UNAVAILABLE,
                    e.isBusy() ? "Đang có người tóm tắt, thử lại sau vài giây" : ErrorCode.AI_UNAVAILABLE.getDefaultMessage());
        }
        SummarySanitizer.Content content;
        try {
            content = sanitizer.sanitize(result.json(), transcript.ids());
        } catch (AiUnavailableException e) {
            log.warn("ai purpose={} trip={} provider={} trả JSON không dùng được ({} ký tự)", PURPOSE, tripId,
                    result.providerLabel(), result.json() == null ? 0 : result.json().length());
            throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        }
        log.info("ai purpose={} provider={} trip={} messages={} chars={} promptTokens={} outputTokens={} ms={}",
                PURPOSE, result.providerLabel(), tripId, transcript.count(), transcript.text().length(),
                result.usage().promptTokens(), result.usage().outputTokens(),
                Duration.ofNanos(System.nanoTime() - started).toMillis());
        return new ChatSummaryResponse(content.overview(), content.decisions(), content.openQuestions(),
                content.actionItems(), content.highlights(), scope, transcript.fromId(), transcript.toId(),
                transcript.count(), transcript.truncated(), false, Instant.now(clock), result.providerLabel());
    }
}
