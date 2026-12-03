package com.tripplanner.chat;

import com.tripplanner.chat.dto.ChatDtos.ChatEvent;
import com.tripplanner.chat.dto.ChatDtos.ChatImageResponse;
import com.tripplanner.chat.dto.ChatDtos.EditMessageRequest;
import com.tripplanner.chat.dto.ChatDtos.MessagePageResponse;
import com.tripplanner.chat.dto.ChatDtos.MessageResponse;
import com.tripplanner.chat.dto.ChatDtos.SendMessageRequest;
import com.tripplanner.chat.dto.ChatDtos.UnreadCountResponse;
import com.tripplanner.chat.link.LinkPreview;
import com.tripplanner.chat.link.LinkPreviewService;
import com.tripplanner.chat.link.LinkPreviewService.LinkPreviewReady;
import com.tripplanner.chat.summary.SummaryCache;
import com.tripplanner.common.BusinessException;
import com.tripplanner.common.ErrorCode;
import com.tripplanner.chat.ws.ChatSessionRegistry;
import com.tripplanner.config.AppProperties;
import com.tripplanner.notification.event.ChatMessagePosted;
import com.tripplanner.trip.TripAccessService;
import com.tripplanner.trip.TripMember;
import com.tripplanner.trip.TripMemberRepository;
import com.tripplanner.trip.TripRole;
import com.tripplanner.user.User;
import com.tripplanner.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Chat nhóm trong chuyến (docs/sdd-trip-chat.md, đợt C1). Gửi tin qua REST: kiểm quyền → validate → giới hạn tần
 * suất → lưu → phát sự kiện qua WebSocket SAU KHI COMMIT. Quyền: mọi thành viên (kể cả VIEWER) đọc và gửi; sửa tin
 * của mình trong {@code editWindowMinutes}; xóa tin của mình, OWNER xóa được tin của người khác.
 */
@Service
public class ChatService {

    static final int PAGE_SIZE = 50;
    static final int MAX_AFTER = 200;

    private final TripAccessService accessService;
    private final TripMemberRepository memberRepository;
    private final TripMessageRepository messageRepository;
    private final UserRepository userRepository;
    private final ChatBroadcaster broadcaster;
    private final ChatRateLimiter rateLimiter;
    private final ChatImageService imageService;
    private final LinkPreviewService linkPreviews;
    private final SummaryCache summaryCache;
    private final Clock clock;
    private final Duration editWindow;
    private final ApplicationEventPublisher events;
    /** Không có khi CHAT_ENABLED=false (không có WebSocket) → coi như không ai đang mở phòng chat. */
    private final ObjectProvider<ChatSessionRegistry> sessionRegistry;

    public ChatService(TripAccessService accessService, TripMemberRepository memberRepository,
                       TripMessageRepository messageRepository, UserRepository userRepository,
                       ChatBroadcaster broadcaster, ChatImageService imageService, LinkPreviewService linkPreviews,
                       SummaryCache summaryCache, AppProperties properties, Clock clock,
                       ApplicationEventPublisher events, ObjectProvider<ChatSessionRegistry> sessionRegistry) {
        this.events = events;
        this.sessionRegistry = sessionRegistry;
        this.summaryCache = summaryCache;
        this.imageService = imageService;
        this.linkPreviews = linkPreviews;
        this.accessService = accessService;
        this.memberRepository = memberRepository;
        this.messageRepository = messageRepository;
        this.userRepository = userRepository;
        this.broadcaster = broadcaster;
        this.rateLimiter = new ChatRateLimiter(clock);
        this.clock = clock;
        this.editWindow = Duration.ofMinutes(properties.chat() == null ? 15 : properties.chat().editWindowMinutes());
    }

    // ---------------------------------------------------------------- đọc

    /** {@code before} null = trang mới nhất. Trả id tăng dần. */
    @Transactional(readOnly = true)
    public MessagePageResponse pageBefore(Long tripId, Long userId, Long before, Integer limit) {
        TripMember me = accessService.require(tripId, userId, TripRole.VIEWER);
        int size = limit == null ? PAGE_SIZE : Math.max(1, Math.min(PAGE_SIZE, limit));
        long cursor = before == null ? Long.MAX_VALUE : before;
        List<TripMessage> rows = new ArrayList<>(
                messageRepository.findPageBefore(tripId, cursor, PageRequest.of(0, size + 1)));
        boolean hasMore = rows.size() > size;
        if (hasMore) {
            rows = rows.subList(0, size);
        }
        Collections.reverse(rows);
        return page(me, rows, hasMore);
    }

    @Transactional(readOnly = true)
    public MessagePageResponse pageAfter(Long tripId, Long userId, long after) {
        TripMember me = accessService.require(tripId, userId, TripRole.VIEWER);
        List<TripMessage> rows = messageRepository.findPageAfter(tripId, after, PageRequest.of(0, MAX_AFTER + 1));
        boolean more = rows.size() > MAX_AFTER;
        return page(me, more ? rows.subList(0, MAX_AFTER) : rows, more);
    }

    @Transactional(readOnly = true)
    public UnreadCountResponse unread(Long tripId, Long userId) {
        accessService.require(tripId, userId, TripRole.VIEWER);
        long lastRead = messageRepository.findLastReadId(tripId, userId);
        return new UnreadCountResponse(messageRepository.countUnread(tripId, userId, lastRead));
    }

    /** Chỉ tăng, không lùi. Mốc lớn hơn tin mới nhất thì kẹp lại. */
    @Transactional
    public UnreadCountResponse markRead(Long tripId, Long userId, long lastReadId) {
        accessService.require(tripId, userId, TripRole.VIEWER);
        long latest = messageRepository.findLatestId(tripId);
        long mark = Math.min(lastReadId, latest);
        if (mark > 0) {
            messageRepository.markRead(tripId, userId, mark);
        }
        long lastRead = messageRepository.findLastReadId(tripId, userId);
        return new UnreadCountResponse(messageRepository.countUnread(tripId, userId, lastRead));
    }

    // ---------------------------------------------------------------- ghi

    @Transactional
    public MessageResponse send(Long tripId, Long userId, SendMessageRequest request) {
        TripMember me = accessService.require(tripId, userId, TripRole.VIEWER);
        boolean hasImages = request.imageKeys() != null && !request.imageKeys().isEmpty();
        String body = hasImages ? optionalBody(request.body()) : cleanBody(request.body());
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BusinessException(ErrorCode.CHAT_RATE_LIMITED);
        }
        List<ChatImage> images = imageService.resolve(tripId, request.imageKeys());
        TripMessage message = TripMessage.builder()
                .tripId(tripId)
                .sender(userRepository.getReferenceById(userId))
                .body(body)
                .linkUrlHash(body == null ? null : linkPreviews.attach(body, userId).orElse(null))
                .createdAt(Instant.now(clock))
                .build();
        message.getImages().addAll(images);
        message = messageRepository.saveAndFlush(message);
        // Gửi tin = đã đọc tới tin này
        messageRepository.markRead(tripId, userId, message.getId());
        String clientId = StringUtils.hasText(request.clientId()) ? request.clientId().trim() : null;
        User sender = me.getUser();
        broadcaster.publishAfterCommit(tripId,
                new ChatEvent("NEW", forRoom(message, sender, false, clientId), null, null));
        // Thông báo đẩy lên điện thoại (listener BEFORE_COMMIT, nuốt mọi lỗi)
        ChatSessionRegistry registry = sessionRegistry.getIfAvailable();
        events.publishEvent(new ChatMessagePosted(tripId, message.getId(), userId, pushPreview(body), images.size(),
                registry == null ? Set.of() : registry.usersSubscribedTo(tripId)));
        return forViewer(message, sender, false, me, clientId);
    }

    @Transactional
    public MessageResponse edit(Long messageId, Long userId, EditMessageRequest request) {
        Access access = require(messageId, userId);
        TripMessage message = access.message();
        if (message.isDeleted()) {
            throw new BusinessException(ErrorCode.MESSAGE_NOT_FOUND);
        }
        if (!message.isSentBy(userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ sửa được tin nhắn của chính mình");
        }
        if (message.getCreatedAt().plus(editWindow).isBefore(Instant.now(clock))) {
            throw new BusinessException(ErrorCode.MESSAGE_EDIT_EXPIRED);
        }
        String body = cleanBody(request.body());
        message.setBody(body);
        message.setLinkUrlHash(linkPreviews.attach(body, userId).orElse(null));
        message.setEditedAt(Instant.now(clock));
        messageRepository.flush();
        summaryCache.invalidateTripAfterCommit(access.tripId());   // bản tóm tắt cũ không được giữ nội dung cũ
        boolean left = !isMember(access.tripId(), message);
        broadcaster.publishAfterCommit(access.tripId(),
                new ChatEvent("EDITED", forRoom(message, message.getSender(), left, null), null, null));
        return forViewer(message, message.getSender(), left, access.me(), null);
    }

    /** Xóa mềm: nội dung bị xóa hẳn khỏi DB, còn lại dòng "Tin nhắn đã bị xóa". Idempotent với tin đã xóa. */
    @Transactional
    public MessageResponse delete(Long messageId, Long userId) {
        Access access = require(messageId, userId);
        TripMessage message = access.message();
        boolean owner = access.me().getRole() == TripRole.OWNER;
        if (!message.isSentBy(userId) && !owner) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Chỉ người gửi hoặc Trưởng nhóm mới xóa được tin này");
        }
        boolean left = !isMember(access.tripId(), message);
        if (!message.isDeleted()) {
            message.setBody(null);
            message.setLinkUrlHash(null);
            imageService.deleteAfterCommit(message.getImages().stream().map(ChatImage::getFileKey).toList());
            message.getImages().clear();
            message.setDeletedAt(Instant.now(clock));
            messageRepository.flush();
            summaryCache.invalidateTripAfterCommit(access.tripId());
            broadcaster.publishAfterCommit(access.tripId(),
                    new ChatEvent("DELETED", forRoom(message, message.getSender(), left, null), null, null));
        }
        return forViewer(message, message.getSender(), left, access.me(), null);
    }

    // ---------------------------------------------------------------- dựng response

    private MessagePageResponse page(TripMember me, List<TripMessage> rows, boolean hasMore) {
        Long tripId = me.getId().getTripId();
        Long myId = me.getId().getUserId();
        Set<Long> memberIds = memberIds(tripId);
        Map<String, LinkPreview> previews = linkPreviews.load(rows.stream()
                .map(TripMessage::getLinkUrlHash).filter(Objects::nonNull).toList());
        List<MessageResponse> messages = rows.stream()
                .map(m -> forViewer(m, m.getSender(), m.getSender() == null || !memberIds.contains(m.getSender().getId()),
                        me, null, previews))
                .toList();
        long lastRead = messageRepository.findLastReadId(tripId, myId);
        return new MessagePageResponse(messages, hasMore, lastRead,
                messageRepository.countUnread(tripId, myId, lastRead));
    }

    /** Bản cho chính người xem: có mine/canEdit/canDelete. */
    private MessageResponse forViewer(TripMessage m, User sender, boolean senderLeft, TripMember me, String clientId) {
        return forViewer(m, sender, senderLeft, me, clientId, linkPreviews.load(hashOf(m)));
    }

    private MessageResponse forViewer(TripMessage m, User sender, boolean senderLeft, TripMember me, String clientId,
                                      Map<String, LinkPreview> previews) {
        Long myId = me.getId().getUserId();
        boolean mine = m.isSentBy(myId);
        boolean deleted = m.isDeleted();
        boolean canEdit = mine && !deleted && m.getBody() != null
                && !m.getCreatedAt().plus(editWindow).isBefore(Instant.now(clock));
        boolean canDelete = !deleted && (mine || me.getRole() == TripRole.OWNER);
        return response(m, sender, senderLeft, mine, canEdit, canDelete, clientId, previews);
    }

    /** Bản phát cho cả phòng: mine/canEdit/canDelete = false, FE tự tính theo senderId. */
    private MessageResponse forRoom(TripMessage m, User sender, boolean senderLeft, String clientId) {
        return response(m, sender, senderLeft, false, false, false, clientId, linkPreviews.load(hashOf(m)));
    }

    private static List<String> hashOf(TripMessage m) {
        return m.getLinkUrlHash() == null ? List.of() : List.of(m.getLinkUrlHash());
    }

    private MessageResponse response(TripMessage m, User sender, boolean senderLeft, boolean mine,
                                     boolean canEdit, boolean canDelete, String clientId,
                                     Map<String, LinkPreview> previews) {
        boolean deleted = m.isDeleted();
        List<ChatImageResponse> images = deleted ? List.of() : IntStream.range(0, m.getImages().size())
                .mapToObj(i -> new ChatImageResponse(i, m.getImages().get(i).getWidth(), m.getImages().get(i).getHeight()))
                .toList();
        var link = deleted || m.getLinkUrlHash() == null ? null
                : linkPreviews.toResponse(previews.get(m.getLinkUrlHash()));
        return new MessageResponse(m.getId(),
                sender == null ? null : sender.getId(),
                sender == null ? "Người dùng đã xóa" : sender.getDisplayName(),
                sender == null ? null : sender.getAvatarUrl(),
                senderLeft,
                m.isDeleted() ? null : m.getBody(),
                m.getCreatedAt(), m.getEditedAt(), m.isDeleted(),
                mine, canEdit, canDelete, clientId, images, link);
    }

    // ---------------------------------------------------------------- helpers

    /** Nội dung xem trước cho thông báo: gọn khoảng trắng, tối đa 120 ký tự (cắt theo code point). */
    static String pushPreview(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        String text = body.strip().replaceAll("\\s+", " ");
        if (text.codePointCount(0, text.length()) <= 120) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, 119)).stripTrailing() + "…";
    }

    private static String cleanBody(String raw) {
        String body = raw == null ? "" : raw.strip();
        if (body.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Tin nhắn không được để trống");
        }
        if (body.length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Tin nhắn tối đa 2000 ký tự");
        }
        return body;
    }

    /** Tin chỉ gồm ảnh: được để trống chữ. */
    private static String optionalBody(String raw) {
        String body = raw == null ? "" : raw.strip();
        if (body.length() > 2000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Tin nhắn tối đa 2000 ký tự");
        }
        return body.isEmpty() ? null : body;
    }

    /** Tải xong xem trước link: phát PREVIEW cho các tin gần đây (24 giờ, tối đa 20) dùng link đó. */
    @EventListener
    @Transactional(readOnly = true)
    public void onLinkPreviewReady(LinkPreviewReady event) {
        List<TripMessage> recent = messageRepository.findRecentByLinkHash(event.urlHash(),
                Instant.now(clock).minus(Duration.ofHours(24)), PageRequest.of(0, 20));
        if (recent.isEmpty()) {
            return;
        }
        Map<String, LinkPreview> previews = linkPreviews.load(List.of(event.urlHash()));
        for (TripMessage m : recent) {
            boolean left = !isMember(m.getTripId(), m);
            broadcaster.publishAfterCommit(m.getTripId(), new ChatEvent("PREVIEW",
                    response(m, m.getSender(), left, false, false, false, null, previews), null, null));
        }
    }

    private Set<Long> memberIds(Long tripId) {
        return memberRepository.findAllWithUserByTripId(tripId).stream()
                .map(m -> m.getId().getUserId())
                .collect(Collectors.toSet());
    }

    private boolean isMember(Long tripId, TripMessage message) {
        return message.getSender() != null
                && memberRepository.findMember(tripId, message.getSender().getId()).isPresent();
    }

    private record Access(TripMessage message, Long tripId, TripMember me) {
    }

    private Access require(Long messageId, Long userId) {
        TripMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MESSAGE_NOT_FOUND));
        TripMember me = accessService.require(message.getTripId(), userId, TripRole.VIEWER);
        return new Access(message, message.getTripId(), me);
    }
}
