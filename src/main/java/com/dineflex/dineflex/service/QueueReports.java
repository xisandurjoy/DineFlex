package com.dineflex.dineflex.service;

import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.repository.TenantData.QueueReportEntry;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.dineflex.dineflex.model.QueueEntry.Status.CALLED;
import static com.dineflex.dineflex.model.QueueEntry.Status.WAITING;

@Service
public class QueueReports {
    private final Tenants tenants;
    private final TenantData data;

    public QueueReports(Tenants tenants, TenantData data) {
        this.tenants = tenants;
        this.data = data;
    }

    public Result generate(Period period, LocalDate start, LocalDate end) {
        var restaurant = tenants.queueStaff(Queues.OPERATORS);
        var policy = restaurant.settings().queuePolicy();
        var range = DateRange.resolve(period, start, end, LocalDate.parse(policy.businessDay(Instant.now())));
        try (var entries = data.queueReportEntries(restaurant.id(), range.start().toString(), range.end().toString(),
                policy.startOfDay(range.start()), policy.startOfDay(range.end().plusDays(1)))) {
            return new Result(restaurant, range, summarize(entries, policy));
        }
    }

    public static Report summarize(Stream<QueueReportEntry> entries, QueuePolicy policy) {
        var hours = IntStream.range(0, 24).mapToObj(hour -> new Counts(String.format(Locale.ROOT, "%02d:00", hour))).toList();
        var sizes = Stream.of("1–2", "3–4", "5–6", "7+").map(Counts::new).toList();
        var days = new TreeMap<String, Counts>();
        var total = new Counts("");
        long completed = 0, waiting = 0, skipped = 0, cancelled = 0, qr = 0, manual = 0;
        double longest = 0;
        var iterator = entries.iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var actions = entry.history() == null ? List.<TenantData.QueueReportAction>of() : entry.history();
            var first = actions.isEmpty() ? null : actions.get(0);
            if (first != null && first.status() == WAITING && first.actor() != null && !first.actor().isBlank()) {
                if ("customer".equals(first.actor())) qr++;
                else manual++;
            }
            switch (Queues.queueStatus(entry.status())) {
                case COMPLETED -> completed++;
                case WAITING -> { if (entry.active()) waiting++; }
                case SKIPPED -> skipped++;
                case CANCELLED -> cancelled++;
                default -> { }
            }
            var created = entry.createdAt();
            var call = actions.stream().filter(action -> action.status() == CALLED && action.at() != null)
                    .filter(action -> created != null && !action.at().isBefore(created)).findFirst().orElse(null);
            Double wait = call == null ? null : Duration.between(created, call.at()).toMillis() / 60000d;
            if (wait != null) longest = Math.max(longest, wait);
            total.add(entry.guests(), wait);
            sizes.get(Math.min(3, Math.max(0, (entry.guests() - 1) / 2))).add(entry.guests(), null);
            if (created != null) {
                hours.get(created.atZone(QueuePolicy.ZONE).getHour()).add(entry.guests(), wait);
            }
            if (entry.businessDay() != null || created != null) {
                var day = entry.businessDay() != null ? entry.businessDay() : policy.businessDay(created);
                days.computeIfAbsent(day, Counts::new).add(entry.guests(), wait);
            }
        }
        return new Report(total.groups, total.guests, completed, waiting, skipped, cancelled, qr, manual,
                total.groups - qr - manual, total.average(), total.waitSamples == 0 ? null : longest,
                hours.stream().map(Counts::point).toList(), days.values().stream().map(Counts::point).toList(),
                sizes.stream().map(Counts::point).toList());
    }

    private static final class Counts {
        private final String label;
        private long groups;
        private long guests;
        private long waitSamples;
        private double waitMinutes;

        private Counts(String label) { this.label = label; }

        private void add(int groupSize, Double wait) {
            groups++;
            guests += groupSize;
            if (wait != null) {
                waitSamples++;
                waitMinutes += wait;
            }
        }

        private Double average() { return waitSamples == 0 ? null : waitMinutes / waitSamples; }
        private Point point() { return new Point(label, groups, guests, average()); }
    }

    public enum Period { TODAY, YESTERDAY, LAST_7, LAST_30, CUSTOM }

    public record DateRange(LocalDate start, LocalDate end) {
        public static DateRange resolve(Period period, LocalDate start, LocalDate end, LocalDate today) {
            return switch (period) {
                case TODAY -> new DateRange(today, today);
                case YESTERDAY -> new DateRange(today.minusDays(1), today.minusDays(1));
                case LAST_7 -> new DateRange(today.minusDays(6), today);
                case LAST_30 -> new DateRange(today.minusDays(29), today);
                case CUSTOM -> {
                    if (start == null || end == null || start.isAfter(end)
                            || start.getYear() < 1 || end.getYear() > 9999) throw Problem.invalid("reports.invalidRange");
                    yield new DateRange(start, end);
                }
            };
        }
    }

    public record Point(String label, long groups, long guests, Double averageWait) {}

    public record Report(long groups, long guests, long completed, long waiting, long skipped, long cancelled,
                         long qr, long manual, long unknown, Double averageWait, Double longestWait,
                         List<Point> hours, List<Point> days, List<Point> groupSizes) {
        public double completionRate() { return percent(completed); }
        public double cancellationRate() { return percent(cancelled); }
        private double percent(long count) { return groups == 0 ? 0 : 100d * count / groups; }
        public long hourlyMax() { return maxGuests(hours); }
        public long dailyMax() { return maxGuests(days); }
        public long groupSizeMax() { return groupSizes.stream().mapToLong(Point::groups).max().orElse(0); }
        private long maxGuests(List<Point> points) { return points.stream().mapToLong(Point::guests).max().orElse(0); }
        public List<String> peakHours() {
            long peak = hourlyMax();
            return hours.stream().filter(point -> peak > 0 && point.guests() == peak).map(Point::label).toList();
        }
    }

    public record Result(Restaurant restaurant, DateRange range, Report report) {}
}
