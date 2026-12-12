package com.dineflex.dineflex;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Staff;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.security.CurrentStaff;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import com.dineflex.dineflex.websocket.LiveUpdates;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.Set;

import static com.dineflex.dineflex.model.QueueEntry.Status.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DomainRulesTests {
    @Test
    void overnightHoursAndDailyResetUseDhakaTime() {
        var policy = new QueuePolicy("04:00", "18:00", "02:00", 2);
        assertFalse(policy.isOpen(Instant.parse("2026-01-01T11:59:59Z")));
        assertTrue(policy.isOpen(Instant.parse("2026-01-01T12:00:00Z")));
        assertTrue(policy.isOpen(Instant.parse("2026-01-01T19:59:59Z")));
        assertFalse(policy.isOpen(Instant.parse("2026-01-01T20:00:00Z")));
        assertEquals("2026-01-01", policy.businessDay(Instant.parse("2026-01-01T21:59:59Z")));
        assertEquals("2026-01-02", policy.businessDay(Instant.parse("2026-01-01T22:00:00Z")));
    }

    @Test
    void pauseAndCapacityStillApplyWhenHoursAreOverridden() {
        var policy = new QueuePolicy("04:00", "18:00", "02:00", 2);
        var closedTime = Instant.parse("2026-01-01T10:00:00Z");
        var voice = Restaurant.VoiceSettings.defaults();
        var scheduled = new Restaurant.Settings("", "", "Asia/Dhaka", false, 180, voice, null, policy, false);
        var forced = new Restaurant.Settings("", "", "Asia/Dhaka", false, 180, voice, null, policy, true);
        var paused = new Restaurant.Settings("", "", "Asia/Dhaka", true, 180, voice, null, policy, true);
        assertEquals(Queues.RegistrationStatus.CLOSED, Queues.registrationStatus(scheduled, closedTime, 0));
        assertEquals(Queues.RegistrationStatus.OPEN, Queues.registrationStatus(forced, closedTime, 1));
        assertEquals(Queues.RegistrationStatus.FULL, Queues.registrationStatus(forced, closedTime, 2));
        assertEquals(Queues.RegistrationStatus.PAUSED, Queues.registrationStatus(paused, closedTime, 2));
    }

    @Test
    void validatesQueueTransitionsAndPhoneNormalization() {
        assertEquals("+8801700000001", Queues.normalizePhone("01700-000001"));
        assertEquals("+8801700000001", Queues.normalizePhone("8801700000001"));
        assertThrows(Problem.class, () -> Queues.normalizePhone("017"));
        assertTrue(Queues.queueAllowed(WAITING, CALLED));
        assertTrue(Queues.queueAllowed(CALLED, CALLED));
        assertTrue(Queues.queueAllowed(CALLED, COMPLETED));
        assertFalse(Queues.queueAllowed(WAITING, COMPLETED));
        assertFalse(Queues.queueAllowed(CANCELLED, CALLED));
        assertTrue(Queues.queueAllowed(SKIPPED, WAITING));
        assertFalse(Queues.queueAllowed(CANCELLED, WAITING));
        assertFalse(Queues.queueAllowed(COMPLETED, WAITING));
        assertEquals(WAITING, Queues.queueStatus(CHECKED_IN));
        assertEquals(COMPLETED, Queues.queueStatus(SEATED));
        assertEquals(SKIPPED, Queues.queueStatus(NO_SHOW));
    }

    @Test
    void waitingFiltersUseInclusiveGuestRanges() {
        assertFalse(Queues.GroupSize.ALL.filter().getCriteriaObject().containsKey("guests"));
        assertEquals(new Document("$gte", 1).append("$lte", 2),
                Queues.GroupSize.ONE_TWO.filter().getCriteriaObject().get("guests"));
        assertEquals(new Document("$gte", 3).append("$lte", 4),
                Queues.GroupSize.THREE_FOUR.filter().getCriteriaObject().get("guests"));
        assertEquals(new Document("$gte", 5).append("$lte", 6),
                Queues.GroupSize.FIVE_SIX.filter().getCriteriaObject().get("guests"));
        assertEquals(new Document("$gte", 7), Queues.GroupSize.SEVEN_PLUS.filter().getCriteriaObject().get("guests"));
    }

    @Test
    void estimatesFromFirstCallsAndRequiresEnoughHistory() {
        var now = Instant.parse("2026-01-01T12:00:00Z");
        var cutoff = now.minusSeconds(7 * 86400);
        var created = now.minusSeconds(3600);
        var recent = List.of(120, 240, 360, 600, 900).stream().map(wait -> new QueueEntry(
                "entry", "tenant-a", 15L, "Guest", "+8801700000001", 3, "hash", true, CALLED,
                created, now.minusSeconds(60), null, List.of(new QueueEntry.Action(WAITING, created, "", ""),
                new QueueEntry.Action(CALLED, created.plusSeconds(wait), "", ""),
                new QueueEntry.Action(CALLED, now.minusSeconds(60), "", "")), 1L)).toList();

        assertEquals(5L, Queues.estimateRemainingMinutes(recent, now.minusSeconds(90), cutoff, now));
        assertEquals(0L, Queues.estimateRemainingMinutes(recent, now.minusSeconds(600), cutoff, now));
        assertNull(Queues.estimateRemainingMinutes(recent.subList(0, 4), now.minusSeconds(90), cutoff, now));
    }

    @Test
    void restoresOriginalSerialAndTrackingLinkOnlyWhenPhoneHasNoActiveEntry() {
        var tenants = mock(Tenants.class);
        var data = mock(TenantData.class);
        var current = mock(CurrentStaff.class);
        var live = mock(LiveUpdates.class);
        var queues = new Queues(tenants, data, null, current, live, new MockEnvironment());
        var restaurant = new Restaurant("tenant-a", "first", "First", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 1L);
        var staff = new Staff("staff", "tenant-a", "owner@example.test", "Owner", "", Role.OWNER, true, Set.of(), 1L);
        var created = Instant.parse("2026-01-01T12:00:00Z");
        var skipped = new QueueEntry("entry", "tenant-a", 15L, "Guest", "+8801700000001", 3, "hash", false,
                SKIPPED, created, created.plusSeconds(20), null, List.of(new QueueEntry.Action(WAITING, created, "", ""),
                new QueueEntry.Action(CALLED, created.plusSeconds(20), "staff", ""),
                new QueueEntry.Action(SKIPPED, created.plusSeconds(30), "staff", "")), 2L);
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        when(current.require(Queues.OPERATORS)).thenReturn(staff);
        when(data.get("tenant-a", "entry", QueueEntry.class)).thenReturn(skipped);
        when(data.exists(eq("tenant-a"), any(), eq(QueueEntry.class))).thenReturn(true, false);

        assertThrows(Problem.class, () -> queues.restore("entry", 1L));
        assertThrows(Problem.class, () -> queues.restore("entry", 2L));
        verify(data, never()).save(any());
        queues.restore("entry", 2L);

        var saved = ArgumentCaptor.forClass(QueueEntry.class);
        verify(data).save(saved.capture());
        var restored = saved.getValue();
        assertTrue(restored.active());
        assertEquals(WAITING, restored.status());
        assertEquals(skipped.serial(), restored.serial());
        assertEquals(skipped.trackingHash(), restored.trackingHash());
        assertTrue(restored.waitingSince().isAfter(skipped.waitingSince()));
        assertNull(restored.calledAt());
        assertEquals(0, restored.callsSinceWaiting());
        verify(live).queueChanged("tenant-a");
    }

    @Test
    void savedCallDeadlineSurvivesChangesToTheDefault() {
        var called = Instant.parse("2026-01-01T12:00:00Z");
        var deadline = called.plusSeconds(90);
        var entry = new QueueEntry("entry", "tenant-a", 15L, "Guest", "+8801700000001", 3, "hash", true,
                CALLED, called.minusSeconds(60), called, null,
                List.of(new QueueEntry.Action(CALLED, called, "staff", "", deadline)), 1L);
        assertEquals(deadline, entry.callDeadline(60));
    }

    @Test
    void usesStaffTenantAndHonorsCurrentPermissionsAndRestaurantActivation() {
        var restaurants = mock(RestaurantRepository.class);
        var current = mock(CurrentStaff.class);
        var tenants = new Tenants(restaurants, current, mock(MongoTemplate.class));
        var settings = Restaurant.Settings.defaults("Asia/Dhaka");
        when(current.require(Role.OWNER)).thenReturn(new Staff("u1", "r1", "owner@example.test", "Owner",
                "", Role.OWNER, true, Set.of("TABLES", "ORDERING"), 0L));
        when(restaurants.findById("r1")).thenReturn(Optional.of(new Restaurant("r1", "first", "First", true, settings, 0L)));
        assertEquals("r1", tenants.queueStaff(Role.OWNER).id());
        when(current.require(Role.OWNER)).thenReturn(new Staff("u1", "r1", "owner@example.test", "Owner",
                "", Role.OWNER, true, Set.of("QUEUE"), 0L));
        assertThrows(Problem.class, () -> tenants.queueStaff(Role.OWNER));
        when(current.require(Role.OWNER)).thenReturn(new Staff("u1", "r1", "owner@example.test", "Owner",
                "", Role.OWNER, true, Set.of(), 0L));
        when(restaurants.findById("r1")).thenReturn(Optional.of(new Restaurant("r1", "first", "First", false, settings, 0L)));
        assertThrows(Problem.class, () -> tenants.queueStaff(Role.OWNER));
    }

    @Test
    void savesVoiceSettingsOnlyForTheAuthorizedTenantAndRefreshesItsTv() {
        var tenants = mock(Tenants.class);
        var mongo = mock(MongoTemplate.class);
        var live = mock(LiveUpdates.class);
        var queues = new Queues(tenants, null, mongo, null, live, new MockEnvironment());
        var restaurant = new Restaurant("tenant-a", "first", "First", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 1L);
        when(tenants.queueStaff(Role.OWNER, Role.MANAGER)).thenReturn(restaurant);
        var voice = new Restaurant.VoiceSettings(true, "en", 2, true, 45, false, 3, 75, 95, false);
        queues.voiceSettings(voice);
        verify(tenants).lock(restaurant);
        verify(mongo).updateFirst(
                argThat(query -> query.getQueryObject().equals(new Document("_id", "tenant-a"))),
                argThat(update -> update.getUpdateObject().equals(new Document("$set", new Document("settings.voice", voice)))),
                eq(Restaurant.class));
        verify(live).queueChanged("tenant-a");
        var invalid = new Restaurant.VoiceSettings(true, "en", 2, true, 12, false, 3, 75, 95, false);
        assertThrows(Problem.class, () -> queues.voiceSettings(invalid));
        verifyNoMoreInteractions(mongo);
    }

    @Test
    void globalVoiceTogglePreservesPolicyAndRejectsManualAnnouncementsWhenOff() {
        var tenants = mock(Tenants.class);
        var mongo = mock(MongoTemplate.class);
        var live = mock(LiveUpdates.class);
        var queues = new Queues(tenants, mock(TenantData.class), mongo, null, live, new MockEnvironment());
        var policy = new Restaurant.VoiceSettings(true, "en", 4, true, 45, false, 3, 60, 80, false);
        var restaurant = new Restaurant("tenant-a", "first", "First", true,
                new Restaurant.Settings("", "", "Asia/Dhaka", false, 180, policy, null), 1L);
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        queues.voiceEnabled(false);
        verify(tenants).lock(restaurant);
        verify(mongo).updateFirst(
                argThat(query -> query.getQueryObject().equals(new Document("_id", "tenant-a"))),
                argThat(update -> {
                    var settings = update.getUpdateObject().get("$set", Document.class);
                    return policy.withEnabled(false).equals(settings.get("settings.voice")) &&
                            settings.get("settings.voiceChangedAt") instanceof Instant;
                }), eq(Restaurant.class));
        verify(live).voiceChanged(eq("tenant-a"), eq(false), longThat(revision -> revision > 0));

        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(new Restaurant("tenant-a", "first", "First", true,
                new Restaurant.Settings("", "", "Asia/Dhaka", false, 180, policy.withEnabled(false), Instant.now()), 1L));
        assertThrows(Problem.class, () -> queues.announceQueue(Queues.VoiceAction.BOTH));
        verifyNoMoreInteractions(live);
    }

    @Test
    void manualAnnouncementsUseTheStaffTenantAndConfiguredUpcomingCountWithoutWriting() {
        var tenants = mock(Tenants.class);
        var data = mock(TenantData.class);
        var mongo = mock(MongoTemplate.class);
        var live = mock(LiveUpdates.class);
        var queues = new Queues(tenants, data, mongo, null, live, new MockEnvironment());
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(new Restaurant("tenant-a", "first", "First", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 1L));
        var called = mock(QueueEntry.class);
        var waiting = mock(QueueEntry.class);
        when(called.serial()).thenReturn(15L);
        when(waiting.serial()).thenReturn(17L);
        var serialOrder = Sort.by("createdAt", "serial", "_id");
        when(data.list(eq("tenant-a"), any(), eq(serialOrder), eq(0), eq(QueueEntry.class))).thenReturn(List.of(called));
        when(data.list(eq("tenant-a"), any(), eq(serialOrder), eq(2), eq(QueueEntry.class))).thenReturn(List.of(waiting));
        queues.announceQueue(Queues.VoiceAction.BOTH);
        verify(live).queueAnnounced("tenant-a", List.of(15L), List.of(17L), 0);
        when(data.list(eq("tenant-a"), any(), eq(serialOrder), eq(2), eq(QueueEntry.class))).thenReturn(List.of());
        assertThrows(Problem.class, () -> queues.announceQueue(Queues.VoiceAction.BOTH));
        verifyNoMoreInteractions(live);
        verifyNoInteractions(mongo);
    }
}
