package com.dineflex.dineflex;

import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.repository.TenantData.QueueReportAction;
import com.dineflex.dineflex.repository.TenantData.QueueReportEntry;
import com.dineflex.dineflex.service.QueueReports;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static com.dineflex.dineflex.model.QueueEntry.Status.*;
import static com.dineflex.dineflex.service.QueueReports.Period.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueueReportsTests {
    @Test
    void summarizesBusinessDaysLocalArrivalHoursAndFirstCalls() {
        var policy = new QueuePolicy("04:30", "", "", null);
        var early = Instant.parse("2026-01-01T21:00:00Z");
        var late = Instant.parse("2026-01-01T23:00:00Z");
        var report = QueueReports.summarize(Stream.of(
                new QueueReportEntry(2, false, COMPLETED, early, null, List.of(
                        new QueueReportAction(WAITING, early, "customer"),
                        new QueueReportAction(CALLED, early.plusSeconds(600), "staff"),
                        new QueueReportAction(CALLED, early.plusSeconds(3300), "staff"))),
                new QueueReportEntry(4, false, CANCELLED, late, "2026-01-02",
                        List.of(new QueueReportAction(WAITING, late, "staff"))),
                new QueueReportEntry(6, true, CHECKED_IN, late, "2026-01-02",
                        List.of(new QueueReportAction(WAITING, late, "staff"))),
                new QueueReportEntry(7, false, NO_SHOW, early, "2026-01-01",
                        List.of(new QueueReportAction(CALLED, early.plusSeconds(1800), "staff")))), policy);

        assertEquals(4, report.groups());
        assertEquals(19, report.guests());
        assertEquals(1, report.completed());
        assertEquals(1, report.waiting());
        assertEquals(1, report.skipped());
        assertEquals(1, report.cancelled());
        assertEquals(1, report.qr());
        assertEquals(2, report.manual());
        assertEquals(1, report.unknown());
        assertEquals(20d, report.averageWait());
        assertEquals(30d, report.longestWait());
        assertEquals(25d, report.completionRate());
        assertEquals(25d, report.cancellationRate());
        assertEquals(20d, report.hours().get(3).averageWait());
        assertEquals(List.of("05:00"), report.peakHours());
        assertEquals(List.of("2026-01-01", "2026-01-02"), report.days().stream().map(QueueReports.Point::label).toList());
        assertEquals(List.of(1L, 1L, 1L, 1L), report.groupSizes().stream().map(QueueReports.Point::groups).toList());
        assertNull(QueueReports.summarize(Stream.empty(), policy).averageWait());
    }

    @Test
    void selectsTenantAndBusinessDayRangeWithoutReadingPrivateFields() {
        var tenants = mock(Tenants.class);
        var mongo = mock(MongoTemplate.class);
        var policy = new QueuePolicy("04:30", "", "", null);
        var settings = new Restaurant.Settings("", "", "Asia/Dhaka", false, 180, null, null, policy, false);
        when(tenants.queueStaff(Queues.OPERATORS))
                .thenReturn(new Restaurant("tenant", "durbin", "Durbin Bangla", true, settings, 0L));
        when(mongo.stream(any(Query.class), eq(QueueReportEntry.class), eq("queue_entries"))).thenReturn(Stream.empty());
        var today = LocalDate.parse("2026-01-02");
        assertEquals(today.minusDays(1), QueueReports.DateRange.resolve(YESTERDAY, null, null, today).start());
        assertEquals(today.minusDays(6), QueueReports.DateRange.resolve(LAST_7, null, null, today).start());
        assertEquals(today.minusDays(29), QueueReports.DateRange.resolve(LAST_30, null, null, today).start());
        assertThrows(Problem.class, () -> QueueReports.DateRange.resolve(CUSTOM, today, today.minusDays(1), today));
        new QueueReports(tenants, new TenantData(mongo)).generate(CUSTOM, today, today);
        var query = ArgumentCaptor.forClass(Query.class);
        verify(mongo).stream(query.capture(), eq(QueueReportEntry.class), eq("queue_entries"));
        var filter = query.getValue().getQueryObject();
        assertEquals("tenant", filter.getString("restaurantId"));
        assertTrue(filter.toString().contains("businessDay"));
        assertTrue(filter.toString().contains("2026-01-01T22:30:00Z"));
        assertTrue(filter.toString().contains("2026-01-02T22:30:00Z"));
        var fields = query.getValue().getFieldsObject();
        assertFalse(fields.containsKey("phone"));
        assertFalse(fields.containsKey("name"));
        assertFalse(fields.containsKey("trackingHash"));
    }
}
