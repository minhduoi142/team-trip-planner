package com.tripplanner.notification.daily;

import com.tripplanner.config.AppProperties;
import com.tripplanner.notification.Db;
import com.tripplanner.notification.NotificationAudience;
import com.tripplanner.notification.NotificationAudience.Snapshot;
import com.tripplanner.notification.NotificationMedium;
import com.tripplanner.notification.NotificationOutbox;
import com.tripplanner.notification.NotificationOutbox.NewNotification;
import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.countdown.CountdownContentBuilder;
import com.tripplanner.notification.countdown.CountdownContentBuilder.TripInfo;
import com.tripplanner.notification.daily.DateReminderContent.Reminder;
import com.tripplanner.notification.daily.ReminderCadence.Cadence;
import com.tripplanner.weather.WeatherService;
import com.tripplanner.weather.dto.TripWeatherResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * Bản tin sáng (docs/sdd-pwa-push.md §5.5), thay job đếm ngược cũ. Mỗi sáng (mặc định 08:00 giờ VN, gửi bù khi khởi
 * động muộn) tạo dòng outbox cho cả email và push:
 * <ul>
 *   <li>Đếm ngược mọi chuyến đã chốt, khởi hành trong {@code countdown-max-days} ngày: push mỗi ngày, email theo
 *       {@link CountdownSchedule}.</li>
 *   <li>Nhắc chốt ngày cho chuyến chưa chốt có ≥ 2 thành viên, tạo trước hôm nay, theo {@link ReminderCadence}.</li>
 * </ul>
 * Mọi dòng hết hạn cuối ngày (giờ VN). {@code dedup_key} chứa ngày nên chạy lại trong ngày không trùng.
 */
@Slf4j
@Component
public class DailyBriefJob {

    private final NamedParameterJdbcTemplate jdbc;
    private final NotificationAudience audience;
    private final NotificationOutbox outbox;
    private final CountdownContentBuilder countdownContent;
    private final DateReminderDataLoader reminderLoader;
    private final WeatherService weatherService;
    private final Clock clock;
    private final AppProperties.Notifications config;

    public DailyBriefJob(NamedParameterJdbcTemplate jdbc, NotificationAudience audience, NotificationOutbox outbox,
                         CountdownContentBuilder countdownContent, DateReminderDataLoader reminderLoader,
                         WeatherService weatherService, Clock clock, AppProperties properties) {
        this.jdbc = jdbc;
        this.audience = audience;
        this.outbox = outbox;
        this.countdownContent = countdownContent;
        this.reminderLoader = reminderLoader;
        this.weatherService = weatherService;
        this.clock = clock;
        this.config = properties.notifications();
    }

    @Scheduled(cron = "${app.notifications.countdown-cron:0 0 8 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void scheduledRun() {
        if (config.schedulerEnabled()) {
            run("lịch hằng ngày");
        }
    }

    /** Gửi bù: server khởi động sau giờ chạy hôm nay (vd tắt máy lúc 08:00) thì chạy luôn. */
    @EventListener(ApplicationReadyEvent.class)
    public void catchUpOnStartup() {
        if (config.schedulerEnabled() && isPastTodaysRun(config.countdownCron(), ZonedDateTime.now(clock))) {
            run("gửi bù khi khởi động");
        }
    }

    private void run(String reason) {
        try {
            int created = runFor(LocalDate.now(clock));
            if (created > 0) {
                log.info("Bản tin sáng ({}): tạo {} thông báo", reason, created);
            }
        } catch (RuntimeException e) {
            log.error("Job bản tin sáng lỗi", e);
        }
    }

    /** @return số dòng thông báo mới tạo (email + push; trùng dedup_key không tính) */
    public int runFor(LocalDate today) {
        Instant expiresAt = today.plusDays(1).atStartOfDay(zone()).toInstant().minusMillis(1);
        return countdowns(today, expiresAt) + dateReminders(today, expiresAt);
    }

    // ---------------------------------------------------------------- đếm ngược

    private int countdowns(LocalDate today, Instant expiresAt) {
        List<TripInfo> trips = jdbc.query("""
                        SELECT id, title, destination, cover_image_url, start_date, end_date
                        FROM trips WHERE start_date BETWEEN :today AND :last
                        ORDER BY start_date, id
                        """,
                new MapSqlParameterSource("today", today).addValue("last", today.plusDays(config.countdownMaxDays())),
                (rs, i) -> new TripInfo(rs.getLong("id"), rs.getString("title"), rs.getString("destination"),
                        rs.getString("cover_image_url"), rs.getObject("start_date", LocalDate.class),
                        rs.getObject("end_date", LocalDate.class)));
        int created = 0;
        for (TripInfo trip : trips) {
            try {
                created += countdownTrip(trip, today, expiresAt);
            } catch (RuntimeException e) {   // 1 chuyến lỗi không chặn các chuyến khác
                log.error("Không tạo được bản tin đếm ngược cho chuyến {}", trip.id(), e);
            }
        }
        return created;
    }

    private int countdownTrip(TripInfo trip, LocalDate today, Instant expiresAt) {
        int daysLeft = (int) ChronoUnit.DAYS.between(today, trip.startDate());
        Snapshot members = audience.load(trip.id(), true, List.of());
        List<Long> emailTo = members.memberIds().stream()
                .filter(id -> members.canReceive(id, NotificationType.COUNTDOWN, NotificationMedium.EMAIL)
                        && CountdownSchedule.emailToday(daysLeft, config.countdownDays(),
                        members.prefsOf(id).countdownEmailDaily(), config.countdownEmailDailyDays()))
                .toList();
        List<Long> pushTo = members.memberIds().stream()
                .filter(id -> members.canReceive(id, NotificationType.COUNTDOWN, NotificationMedium.PUSH))
                .toList();
        if (emailTo.isEmpty() && pushTo.isEmpty()) {
            return 0;
        }
        // Job không chạy trong transaction: gọi API thời tiết ở đây không giữ kết nối DB. Xa hơn 16 ngày thì chưa có
        // dự báo nên khỏi gọi.
        TripWeatherResponse weather = daysLeft <= CountdownLevel.FORECAST_DAYS ? weather(trip.id()) : null;
        Map<String, Object> shared = countdownContent.shared(trip, daysLeft, members.memberIds().size(), weather);
        String dedup = "CD:" + trip.id() + ":%d:" + trip.startDate() + ":" + daysLeft;
        int created = 0;
        for (long userId : members.memberIds()) {
            boolean email = emailTo.contains(userId);
            boolean push = pushTo.contains(userId);
            if (!email && !push) {
                continue;
            }
            Map<String, Object> payload = countdownContent.forRecipient(shared, trip.id(), userId);
            String key = dedup.formatted(userId);
            if (email && enqueue(userId, trip.id(), NotificationType.COUNTDOWN, payload, key,
                    NotificationMedium.EMAIL, expiresAt)) {
                created++;
            }
            if (push && enqueue(userId, trip.id(), NotificationType.COUNTDOWN, payload, "P:" + key,
                    NotificationMedium.PUSH, expiresAt)) {
                created++;
            }
        }
        return created;
    }

    /** Thời tiết cho bản tin; lỗi gì cũng chỉ làm mất khối thời tiết. */
    private TripWeatherResponse weather(long tripId) {
        try {
            return weatherService.tripWeatherForSystem(tripId);
        } catch (RuntimeException e) {
            log.warn("Không lấy được thời tiết cho bản tin của chuyến {}: {}", tripId, e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------- nhắc chốt ngày

    private int dateReminders(LocalDate today, Instant expiresAt) {
        AppProperties.Reminder reminder = config.reminder();
        if (!reminder.enabled()) {
            return 0;
        }
        Instant todayStart = today.atStartOfDay(zone()).toInstant();
        List<Long> tripIds = jdbc.queryForList("""
                        SELECT t.id FROM trips t
                        WHERE t.start_date IS NULL AND t.created_at < :todayStart
                          AND (SELECT COUNT(*) FROM trip_members m WHERE m.trip_id = t.id) >= 2
                        ORDER BY t.id
                        """,
                new MapSqlParameterSource("todayStart", Db.utc(todayStart)), Long.class);
        int created = 0;
        for (long tripId : tripIds) {
            try {
                created += reminderTrip(tripId, today, expiresAt, reminder);
            } catch (RuntimeException e) {
                log.error("Không tạo được nhắc chốt ngày cho chuyến {}", tripId, e);
            }
        }
        return created;
    }

    private int reminderTrip(long tripId, LocalDate today, Instant expiresAt, AppProperties.Reminder reminder) {
        Optional<DateReminderDataLoader.Loaded> loaded = reminderLoader.load(tripId, today, zone());
        if (loaded.isEmpty()) {
            return 0;
        }
        DateReminderContent.TripState state = loaded.get().state();
        Cadence cadence = ReminderCadence.decide(today, loaded.get().lastActivity(), state.plannedEnd(),
                state.rangeTooShort(), reminder.weeklyAfterIdleDays(), reminder.stopAfterIdleDays());
        boolean finalNotice = cadence == Cadence.FINAL;
        if (!finalNotice && !ReminderCadence.sendsToday(cadence, today, reminder.weeklyDay())) {
            return 0;
        }
        Snapshot members = audience.load(tripId, true, List.of());
        int created = 0;
        for (long userId : members.memberIds()) {
            Optional<Reminder> content = finalNotice ? DateReminderContent.finalFor(state, userId)
                    : DateReminderContent.forRecipient(state, userId, reminder.readyRatio());
            if (content.isEmpty()) {
                continue;
            }
            Reminder r = content.get();
            String key = finalNotice ? "DRF:" + tripId + ":" + userId + ":" + state.plannedEnd()
                    : "DR:" + tripId + ":" + userId + ":" + today;
            for (NotificationMedium medium : NotificationMedium.values()) {
                if (members.canReceive(userId, r.type(), medium) && enqueue(userId, tripId, r.type(), r.payload(),
                        medium == NotificationMedium.PUSH ? "P:" + key : key, medium, expiresAt)) {
                    created++;
                }
            }
        }
        return created;
    }

    // ---------------------------------------------------------------- helpers

    private boolean enqueue(long userId, long tripId, NotificationType type, Map<String, Object> payload, String key,
                            NotificationMedium medium, Instant expiresAt) {
        return outbox.enqueue(new NewNotification(userId, tripId, type, payload, key, null, clock.instant(), medium,
                expiresAt));
    }

    private ZoneId zone() {
        return clock.getZone();
    }

    /** Hôm nay cron đã tới giờ chạy chưa (vd 08:00 → true nếu bây giờ ≥ 08:00). */
    public static boolean isPastTodaysRun(String cron, ZonedDateTime now) {
        ZonedDateTime startOfDay = now.toLocalDate().atStartOfDay(now.getZone());
        ZonedDateTime firstRunToday = CronExpression.parse(cron).next(startOfDay.minusNanos(1));
        return firstRunToday != null && firstRunToday.toLocalDate().equals(now.toLocalDate())
                && !now.isBefore(firstRunToday);
    }
}
