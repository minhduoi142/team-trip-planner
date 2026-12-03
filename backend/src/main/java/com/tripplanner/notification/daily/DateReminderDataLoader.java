package com.tripplanner.notification.daily;

import com.tripplanner.availability.AvailabilityService;
import com.tripplanner.availability.AvailabilityStatus;
import com.tripplanner.availability.AvailabilitySuggester;
import com.tripplanner.notification.Db;
import com.tripplanner.notification.daily.DateReminderContent.BestWindow;
import com.tripplanner.notification.daily.DateReminderContent.TripState;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Đọc dữ liệu nhắc chốt ngày của 1 chuyến bằng JDBC (docs/sdd-pwa-push.md §5.5): thành viên, ai đã điền lịch rảnh,
 * khung tốt nhất (tính như {@code AvailabilityService.buildMatrix}, chỉ các ngày từ hôm nay) và ngày có hoạt động gần
 * nhất.
 */
@Component
public class DateReminderDataLoader {

    private final NamedParameterJdbcTemplate jdbc;

    public DateReminderDataLoader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Dữ liệu chuyến + ngày có hoạt động gần nhất (giờ VN). */
    public record Loaded(TripState state, LocalDate lastActivity) {
    }

    private record TripRow(long id, String title, LocalDate plannedStart, LocalDate plannedEnd, Integer length,
                           Instant updatedAt) {
    }

    private record MemberRow(long userId, String role, String name, Instant joinedAt) {
    }

    public Optional<Loaded> load(long tripId, LocalDate today, ZoneId zone) {
        MapSqlParameterSource trip = new MapSqlParameterSource("tripId", tripId);
        List<TripRow> trips = jdbc.query("""
                        SELECT id, title, planned_start_date, planned_end_date, trip_length_days, updated_at
                        FROM trips WHERE id = :tripId AND start_date IS NULL
                        """, trip,
                (rs, i) -> new TripRow(rs.getLong("id"), rs.getString("title"),
                        rs.getObject("planned_start_date", LocalDate.class),
                        rs.getObject("planned_end_date", LocalDate.class),
                        (Integer) rs.getObject("trip_length_days", Integer.class),
                        Db.instant(rs.getObject("updated_at", LocalDateTime.class))));
        if (trips.isEmpty()) {
            return Optional.empty();
        }
        TripRow t = trips.get(0);
        List<MemberRow> members = jdbc.query("""
                        SELECT m.user_id, m.role, u.display_name, m.joined_at
                        FROM trip_members m JOIN users u ON u.id = m.user_id
                        WHERE m.trip_id = :tripId
                        ORDER BY m.joined_at, m.user_id
                        """, trip,
                (rs, i) -> new MemberRow(rs.getLong("user_id"), rs.getString("role"), rs.getString("display_name"),
                        Db.instant(rs.getObject("joined_at", LocalDateTime.class))));
        long ownerId = members.stream().filter(m -> "OWNER".equals(m.role())).mapToLong(MemberRow::userId)
                .findFirst().orElse(-1L);
        List<Long> memberIds = members.stream().map(MemberRow::userId).toList();
        Map<Long, String> names = new HashMap<>();
        members.forEach(m -> names.put(m.userId(), m.name()));

        boolean hasRange = t.plannedStart() != null && t.plannedEnd() != null;
        Set<Long> responded = new HashSet<>();
        BestWindow best = null;
        boolean rangeTooShort = false;
        if (hasRange) {
            LocalDate cap = t.plannedStart().plusDays(AvailabilityService.MAX_SURVEY_DAYS - 1L);
            LocalDate last = t.plannedEnd().isAfter(cap) ? cap : t.plannedEnd();
            Map<Long, Map<LocalDate, AvailabilityStatus>> byUser = new LinkedHashMap<>();
            memberIds.forEach(id -> byUser.put(id, new HashMap<>()));
            jdbc.query("""
                            SELECT user_id, avail_date, status FROM member_availabilities
                            WHERE trip_id = :tripId AND avail_date BETWEEN :first AND :last
                            """,
                    new MapSqlParameterSource("tripId", tripId).addValue("first", t.plannedStart())
                            .addValue("last", last),
                    rs -> {
                        Map<LocalDate, AvailabilityStatus> days = byUser.get(rs.getLong("user_id"));
                        if (days != null) {
                            days.put(rs.getObject("avail_date", LocalDate.class),
                                    AvailabilityStatus.valueOf(rs.getString("status")));
                        }
                    });
            byUser.forEach((id, days) -> {
                if (!days.isEmpty()) {
                    responded.add(id);
                }
            });
            int length = t.length() != null ? t.length() : AvailabilityService.DEFAULT_TRIP_LENGTH;
            List<LocalDate> future = new ArrayList<>();
            for (LocalDate d = today.isAfter(t.plannedStart()) ? today : t.plannedStart(); !d.isAfter(last);
                 d = d.plusDays(1)) {
                future.add(d);
            }
            // Khoảng đã qua hẳn thì là "đã qua" (FINAL theo plannedEnd), không tính là "quá ngắn"
            rangeTooShort = !t.plannedEnd().isBefore(today) && future.size() < length;
            if (!future.isEmpty() && future.size() >= length) {
                AvailabilitySuggester.Result result = AvailabilitySuggester.suggest(future, length, memberIds, byUser);
                if (!result.suggestions().isEmpty()) {
                    AvailabilitySuggester.Window w = result.suggestions().get(0);
                    best = new BestWindow(w.startDate(), w.endDate(), w.availableUserIds().size());
                }
            }
        }

        Instant lastActivity = t.updatedAt();
        lastActivity = later(lastActivity, members.stream().map(MemberRow::joinedAt).filter(java.util.Objects::nonNull)
                .max(Instant::compareTo).orElse(null));
        lastActivity = later(lastActivity, maxInstant(
                "SELECT MAX(updated_at) FROM member_availabilities WHERE trip_id = :tripId", trip));
        lastActivity = later(lastActivity, maxInstant(
                "SELECT MAX(created_at) FROM trip_messages WHERE trip_id = :tripId", trip));

        TripState state = new TripState(tripId, t.title(), ownerId, memberIds, names, responded, t.plannedStart(),
                t.plannedEnd(), rangeTooShort, best);
        return Optional.of(new Loaded(state, lastActivity == null ? null : LocalDate.ofInstant(lastActivity, zone)));
    }

    private Instant maxInstant(String sql, MapSqlParameterSource params) {
        LocalDateTime value = jdbc.queryForObject(sql, params, LocalDateTime.class);
        return Db.instant(value);
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }
}
