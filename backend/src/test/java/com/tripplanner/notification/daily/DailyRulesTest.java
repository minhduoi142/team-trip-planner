package com.tripplanner.notification.daily;

import static org.assertj.core.api.Assertions.assertThat;

import com.tripplanner.notification.NotificationType;
import com.tripplanner.notification.daily.CountdownHints.Kind;
import com.tripplanner.notification.daily.DateReminderContent.BestWindow;
import com.tripplanner.notification.daily.DateReminderContent.Reminder;
import com.tripplanner.notification.daily.DateReminderContent.TripState;
import com.tripplanner.notification.daily.ReminderCadence.Cadence;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Luật thuần của bản tin sáng (docs/sdd-pwa-push.md §3). */
class DailyRulesTest {

    private static final List<Integer> MILESTONES = List.of(7, 3, 1, 0);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);   // thứ Hai

    @Test
    void countdownLevels() {
        assertThat(CountdownLevel.of(0)).isEqualTo(CountdownLevel.TODAY);
        assertThat(CountdownLevel.of(1)).isEqualTo(CountdownLevel.SOON);
        assertThat(CountdownLevel.of(3)).isEqualTo(CountdownLevel.SOON);
        assertThat(CountdownLevel.of(4)).isEqualTo(CountdownLevel.WEEKS);
        assertThat(CountdownLevel.of(16)).isEqualTo(CountdownLevel.WEEKS);
        assertThat(CountdownLevel.of(17)).isEqualTo(CountdownLevel.FAR);
        assertThat(CountdownLevel.FAR.showsPreparation()).isFalse();
        assertThat(CountdownLevel.WEEKS.showsDay1()).isFalse();
    }

    @Test
    void emailSchedule() {
        // Hằng ngày trong 30 ngày cuối, trước đó mỗi tuần
        assertThat(CountdownSchedule.emailToday(5, MILESTONES, true, 30)).isTrue();
        assertThat(CountdownSchedule.emailToday(30, MILESTONES, true, 30)).isTrue();
        assertThat(CountdownSchedule.emailToday(31, MILESTONES, true, 30)).isFalse();
        assertThat(CountdownSchedule.emailToday(35, MILESTONES, true, 30)).isTrue();
        assertThat(CountdownSchedule.emailToday(200, MILESTONES, true, 0)).isTrue();   // 0 = luôn hằng ngày
        // Chỉ các mốc
        assertThat(CountdownSchedule.emailToday(5, MILESTONES, false, 30)).isFalse();
        assertThat(CountdownSchedule.emailToday(7, MILESTONES, false, 30)).isTrue();
        assertThat(CountdownSchedule.emailToday(0, MILESTONES, false, 30)).isTrue();
        assertThat(CountdownSchedule.emailToday(-1, MILESTONES, true, 30)).isFalse();
    }

    @Test
    void hintsInPriorityOrder() {
        assertThat(CountdownHints.pick(9, List.of("Đặt xe", "Mua sim", "Đổi tiền"), false, 6).text())
                .isEqualTo("Bạn còn 3 việc: Đặt xe, Mua sim…");
        assertThat(CountdownHints.pick(9, List.of(), false, 6).kind()).isEqualTo(Kind.NO_ITINERARY);
        assertThat(CountdownHints.pick(9, List.of(), true, 6).text()).isEqualTo("6 món chưa xếp vào vali");
        assertThat(CountdownHints.pick(40, List.of(), true, 6).text()).isEqualTo("Còn 40 ngày nữa thôi!");
        assertThat(CountdownHints.pick(9, List.of(), true, 0).kind()).isEqualTo(Kind.DEFAULT);
    }

    @Test
    void pushTextByLevel() {
        CountdownHints.Hint hint = CountdownHints.pick(2, List.of("Đặt xe"), true, 0);
        assertThat(CountdownPushText.of(0, "Đà Lạt", "06:30 Tập trung", "Trắng – be", null, hint).body())
                .isEqualTo("06:30 Tập trung · Dress code Trắng – be");
        CountdownPushText.Text soon = CountdownPushText.of(2, "Đà Lạt", null, null, "☀️ Trời quang · 18–24°C", hint);
        assertThat(soon.title()).isEqualTo("🌤️ Còn 2 ngày · Đà Lạt");
        assertThat(soon.body()).isEqualTo("☀️ Trời quang · 18–24°C · Bạn còn 1 việc: Đặt xe");
        assertThat(soon.tab()).isEqualTo("checklist");
        assertThat(CountdownPushText.of(1, "Đà Lạt", null, null, null, hint).tab()).isEqualTo("itinerary");
        assertThat(CountdownPushText.of(42, "Đà Lạt", null, null, null, hint).title()).isEqualTo("⏳ Còn 42 ngày · Đà Lạt");
    }

    @Test
    void reminderCadence() {
        LocalDate end = TODAY.plusDays(20);
        assertThat(ReminderCadence.decide(TODAY, TODAY.minusDays(3), end, false, 14, 60)).isEqualTo(Cadence.DAILY);
        assertThat(ReminderCadence.decide(TODAY, TODAY.minusDays(15), end, false, 14, 60)).isEqualTo(Cadence.WEEKLY);
        assertThat(ReminderCadence.decide(TODAY, TODAY.minusDays(61), end, false, 14, 60)).isEqualTo(Cadence.STOP);
        assertThat(ReminderCadence.decide(TODAY, TODAY, TODAY.minusDays(1), false, 14, 60)).isEqualTo(Cadence.FINAL);
        assertThat(ReminderCadence.decide(TODAY, TODAY, end, true, 14, 60)).isEqualTo(Cadence.FINAL);
        assertThat(ReminderCadence.decide(TODAY, TODAY, null, false, 14, 60)).isEqualTo(Cadence.DAILY);

        assertThat(ReminderCadence.sendsToday(Cadence.WEEKLY, TODAY, DayOfWeek.MONDAY)).isTrue();
        assertThat(ReminderCadence.sendsToday(Cadence.WEEKLY, TODAY.plusDays(1), DayOfWeek.MONDAY)).isFalse();
        assertThat(ReminderCadence.sendsToday(Cadence.STOP, TODAY, DayOfWeek.MONDAY)).isFalse();
    }

    @Test
    void reminderTextPerRecipient() {
        Map<Long, String> names = Map.of(1L, "Linh", 2L, "Mai", 3L, "Lan", 4L, "Ngọc", 5L, "Thảo", 6L, "Vy");
        List<Long> members = List.of(1L, 2L, 3L, 4L, 5L, 6L);
        TripState waiting = state(members, names, Set.of(1L), new BestWindow(TODAY.plusDays(6), TODAY.plusDays(8), 1));

        assertThat(DateReminderContent.forRecipient(waiting, 1L, 0.7).orElseThrow().body())
                .isEqualTo("1/6 người đã điền · đang chờ Mai, Lan, Ngọc và 2 người khác");
        Reminder notYet = DateReminderContent.forRecipient(waiting, 2L, 0.7).orElseThrow();
        assertThat(notYet.kind()).isEqualTo(DateReminderContent.Kind.NOT_RESPONDED);
        assertThat(notYet.payload()).containsEntry("pushTab", "availability");

        TripState ready = state(members, names, Set.copyOf(members),
                new BestWindow(TODAY.plusDays(6), TODAY.plusDays(8), 5));
        Reminder owner = DateReminderContent.forRecipient(ready, 1L, 0.7).orElseThrow();
        assertThat(owner.kind()).isEqualTo(DateReminderContent.Kind.READY);
        assertThat(owner.body()).isEqualTo("13–15/12: 5/6 người rảnh · Chốt ngay");
        assertThat(DateReminderContent.forRecipient(ready, 2L, 0.7).orElseThrow().body())
                .isEqualTo("Mọi người đã điền lịch rảnh · chờ Trưởng nhóm chốt ngày");
        // 4/6 < 70%: chưa mời chốt
        TripState notReady = state(members, names, Set.copyOf(members),
                new BestWindow(TODAY.plusDays(6), TODAY.plusDays(8), 4));
        assertThat(DateReminderContent.forRecipient(notReady, 1L, 0.7).orElseThrow().kind())
                .isEqualTo(DateReminderContent.Kind.ALL_RESPONDED);

        TripState noRange = new TripState(9, "Đà Lạt", 1L, members, names, Set.of(), null, null, false, null);
        assertThat(DateReminderContent.forRecipient(noRange, 1L, 0.7).orElseThrow().kind())
                .isEqualTo(DateReminderContent.Kind.NO_RANGE);
        assertThat(DateReminderContent.forRecipient(noRange, 2L, 0.7)).isEmpty();

        Optional<Reminder> fin = DateReminderContent.finalFor(waiting, 1L);
        assertThat(fin.orElseThrow().type()).isEqualTo(NotificationType.DATE_REMINDER_FINAL);
        assertThat(DateReminderContent.finalFor(waiting, 2L)).isEmpty();
    }

    @Test
    void dateRanges() {
        assertThat(DateReminderContent.range(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 15)))
                .isEqualTo("13–15/12");
        assertThat(DateReminderContent.range(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 2)))
                .isEqualTo("30/12–02/01");
    }

    private static TripState state(List<Long> members, Map<Long, String> names, Set<Long> responded,
                                   BestWindow best) {
        return new TripState(9, "Đà Lạt", 1L, members, names, responded, TODAY.plusDays(1), TODAY.plusDays(30),
                false, best);
    }
}
