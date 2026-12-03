package com.tripplanner.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Tuỳ chọn nhận email và thông báo điện thoại. Không có dòng = mọi thứ bật ({@link #defaults(Long, Instant)}). */
@Entity
@Table(name = "user_notification_prefs")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserNotificationPrefs {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "email_enabled", nullable = false)
    private boolean emailEnabled;

    @Column(name = "countdown_enabled", nullable = false)
    private boolean countdownEnabled;

    @Column(name = "member_enabled", nullable = false)
    private boolean memberEnabled;

    @Column(name = "expense_enabled", nullable = false)
    private boolean expenseEnabled;

    /** Email nhắc chốt ngày (docs/sdd-pwa-push.md §3.2). */
    @Column(name = "planning_enabled", nullable = false)
    private boolean planningEnabled;

    /** true = email đếm ngược hằng ngày (30 ngày cuối, trước đó hằng tuần); false = chỉ các mốc 7-3-1-0. */
    @Column(name = "countdown_email_daily", nullable = false)
    private boolean countdownEmailDaily;

    /** Công tắc tổng cho thông báo trên điện thoại (mọi thiết bị). */
    @Column(name = "push_enabled", nullable = false)
    private boolean pushEnabled;

    @Column(name = "push_countdown_enabled", nullable = false)
    private boolean pushCountdownEnabled;

    @Column(name = "push_planning_enabled", nullable = false)
    private boolean pushPlanningEnabled;

    @Column(name = "push_member_enabled", nullable = false)
    private boolean pushMemberEnabled;

    @Column(name = "push_expense_enabled", nullable = false)
    private boolean pushExpenseEnabled;

    /** Đẩy tin chat mới (docs/sdd-pwa-push.md §5.9). */
    @Column(name = "push_chat_enabled", nullable = false)
    private boolean pushChatEnabled;

    /** Ẩn nội dung tin chat trên màn hình khoá: chỉ hiện "N tin nhắn mới". */
    @Column(name = "push_hide_content", nullable = false)
    private boolean pushHideContent;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static UserNotificationPrefs defaults(Long userId, Instant now) {
        return new UserNotificationPrefs(userId, true, true, true, true, true, true, true, true, true, true, true,
                true, false, now);
    }

    /** Loại email này có bật không (chưa tính công tắc tổng {@link #isEmailEnabled()}). */
    public boolean isCategoryEnabled(NotificationCategory category) {
        return switch (category) {
            case COUNTDOWN -> countdownEnabled;
            case MEMBER -> memberEnabled;
            case EXPENSE -> expenseEnabled;
            case PLANNING -> planningEnabled;
            case CHAT -> false;   // chat không có email
        };
    }

    public void setCategoryEnabled(NotificationCategory category, boolean enabled) {
        switch (category) {
            case COUNTDOWN -> countdownEnabled = enabled;
            case MEMBER -> memberEnabled = enabled;
            case EXPENSE -> expenseEnabled = enabled;
            case PLANNING -> planningEnabled = enabled;
            case CHAT -> {
                // chat không có email: không có gì để tắt
            }
        }
    }

    /** Loại thông báo điện thoại này có bật không (chưa tính công tắc tổng {@link #isPushEnabled()}). */
    public boolean isPushCategoryEnabled(NotificationCategory category) {
        return switch (category) {
            case COUNTDOWN -> pushCountdownEnabled;
            case MEMBER -> pushMemberEnabled;
            case EXPENSE -> pushExpenseEnabled;
            case PLANNING -> pushPlanningEnabled;
            case CHAT -> pushChatEnabled;
        };
    }

    /** Công tắc tổng + loại, theo đường gửi. */
    public boolean allows(NotificationCategory category, NotificationMedium medium) {
        return medium == NotificationMedium.EMAIL
                ? emailEnabled && isCategoryEnabled(category)
                : pushEnabled && isPushCategoryEnabled(category);
    }
}
