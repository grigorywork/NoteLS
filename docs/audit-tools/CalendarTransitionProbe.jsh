import java.time.*;
import java.time.zone.*;
import java.util.*;
import com.notessync.app.ui.calendar.*;
import com.notessync.app.ui.tasks.*;

void check(boolean condition, String detail) {
    if (!condition) throw new IllegalStateException(detail);
}

void examine(LocalDateTime local, ZoneId zone) {
    var offsets = zone.getRules().getValidOffsets(local);
    Long at = TaskDeadlines.INSTANCE.localTimeMillis(local.toLocalDate(), local.toLocalTime(), zone);
    if (offsets.isEmpty()) {
        check(at == null, "Missing local time was accepted at " + zone + " " + local);
        return;
    }
    var expected = ZonedDateTime.ofStrict(local, offsets.getFirst(), zone).toInstant().toEpochMilli();
    check(at != null && at == expected, "Wrong instant at " + zone + " " + local);
    check(TaskDeadlines.INSTANCE.valid(at), "Supported date outside deadline window at " + zone + " " + local);
    check(Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime().equals(local), "Deadline failed local round trip");
}

void auditCalendar() {
    int grids = 0;
    for (var month = YearMonth.of(1900, 1); month.getYear() <= 2100; month = month.plusMonths(1)) {
        var grid = CalendarMath.INSTANCE.grid(month);
        check(grid.size() == 42 && grid.getFirst().getDate().getDayOfWeek() == DayOfWeek.MONDAY, "Invalid grid for " + month);
        for (int i = 0; i < grid.size(); i++) {
            var date = grid.get(i).getDate();
            check((i == 0 || grid.get(i - 1).getDate().plusDays(1).equals(date)) &&
                grid.get(i).getInMonth() == YearMonth.from(date).equals(month), "Incorrect month cell " + date);
        }
        check(grid.stream().filter(CalendarCell::getInMonth).count() == month.lengthOfMonth(), "Missing dates for " + month);
        grids++;
    }
    var floor = Instant.parse("1900-01-02T00:00:00Z");
    var ceiling = Instant.parse("2100-12-30T00:00:00Z");
    int zones = 0;
    int transitions = 0;
    int gaps = 0;
    int overlaps = 0;
    int midnightBounds = 0;
    int badBounds = 0;
    var affectedZones = new TreeSet<String>();
    Instant mostRecent = Instant.MIN;
    String latestExample = "";
    for (String id : new TreeSet<>(ZoneId.getAvailableZoneIds())) {
        var zone = ZoneId.of(id);
        var rules = zone.getRules();
        examine(LocalDateTime.of(1900, 1, 1, 0, 0), zone);
        examine(LocalDateTime.of(2100, 12, 31, 23, 59), zone);
        zones++;
        for (var t = rules.nextTransition(floor); t != null && t.getInstant().isBefore(ceiling); t = rules.nextTransition(t.getInstant())) {
            var low = t.isGap() ? t.getDateTimeBefore() : t.getDateTimeAfter();
            var high = t.isGap() ? t.getDateTimeAfter() : t.getDateTimeBefore();
            examine(low.minusSeconds(1), zone);
            examine(low, zone);
            examine(low.plusSeconds(Math.abs(t.getDuration().toSeconds()) / 2), zone);
            examine(high.minusSeconds(1), zone);
            examine(high, zone);
            if (t.isGap()) gaps++; else overlaps++;
            for (var now : List.of(t.getInstant().minusMillis(1), t.getInstant())) {
                var day = now.atZone(zone).toLocalDate();
                var bounds = TaskDeadlines.INSTANCE.dayBounds(now.toEpochMilli(), zone);

                if (bounds.getFirst() > now.toEpochMilli() || bounds.getSecond() <= now.toEpochMilli()) {
                    badBounds++;
                    affectedZones.add(id);
                    if (now.isAfter(mostRecent)) {
                        mostRecent = now;
                        long refresh = TaskDeadlines.INSTANCE.nextRefresh(now.toEpochMilli(), null, zone, now.toEpochMilli());
                        latestExample = String.format("zone=%s now=%s local=%s windowEnd=%s scheduledRefresh=%s",
                            id, now, now.atZone(zone), Instant.ofEpochMilli(bounds.getSecond()), Instant.ofEpochMilli(refresh));
                    }
                }
                check(Instant.ofEpochMilli(bounds.getFirst()).atZone(zone).toLocalDate().equals(day), "Wrong first day " + zone + " " + now);
                check(Instant.ofEpochMilli(bounds.getSecond()).atZone(zone).toLocalDate().isAfter(day), "Wrong next day " + zone + " " + now);
                midnightBounds++;
            }
            transitions++;
        }
    }
    System.out.printf("CHECKED grids=%d zones=%d transitions=%d gaps=%d overlaps=%d deadlineConversionChecks=%d dayBoundsChecks=%d tzdb=%s%n",
        grids, zones, transitions, gaps, overlaps, zones * 2 + transitions * 5, midnightBounds, ZoneRulesProvider.getVersions("Europe/Berlin").lastKey());
    System.out.printf("BAD dayBounds=%d affectedZones=%s latest=%s%n", badBounds, affectedZones, latestExample);
}

auditCalendar();
/exit
