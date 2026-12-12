package com.dineflex.dineflex.service;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.security.CurrentStaff;
import com.dineflex.dineflex.security.LocalDemoAccess;
import com.dineflex.dineflex.utility.Tokens;
import com.dineflex.dineflex.websocket.LiveUpdates;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.dineflex.dineflex.model.QueueEntry.Status.*;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

@Service
public class Queues {
    public static final Role[] OPERATORS = {Role.OWNER, Role.MANAGER, Role.RECEPTIONIST};
    private static final String DEMO_CONTACT_PREFIX = "+99900000";
    private static final Set<QueueEntry.Status> QUEUE_WAITING = Set.of(WAITING, CHECKED_IN);
    private static final Set<QueueEntry.Status> QUEUE_HISTORY = Set.of(COMPLETED, SKIPPED, CANCELLED, SEATED, NO_SHOW);
    private static final Sort FIFO = Sort.by("createdAt", "serial", "_id");
    private final Tenants tenants;
    private final TenantData data;
    private final MongoTemplate mongo;
    private final CurrentStaff staff;
    private final LiveUpdates live;
    private final boolean onlineDemo;

    public Queues(Tenants tenants, TenantData data, MongoTemplate mongo, CurrentStaff staff, LiveUpdates live,
                  Environment environment) {
        this.tenants = tenants;
        this.data = data;
        this.mongo = mongo;
        this.staff = staff;
        this.live = live;
        this.onlineDemo = LocalDemoAccess.onlineEnabled(environment);
    }

    @Transactional
    public Registration register(String slug, String name, String phone, int guests) {
        return register(tenants.publicRestaurant(slug), name, phone, guests, "customer");
    }

    @Transactional
    public Registration walkIn(String name, String phone, int guests) {
        return register(tenants.queueStaff(OPERATORS), name, phone, guests, staff.require(OPERATORS).id());
    }

    private Registration register(Restaurant restaurant, String name, String phone, int guests, String actor) {
        tenants.lock(restaurant);
        var now = Instant.now();
        var status = registrationStatus(restaurant, now);
        if (status != RegistrationStatus.OPEN) throw Problem.conflict(status.message());
        String normalized;
        if (onlineDemo) {
            if (!phone.matches("[0-9]{4}")) throw Problem.invalid("queue.demoCodeHint");
            normalized = DEMO_CONTACT_PREFIX + phone;
        } else {
            normalized = normalizePhone(phone);
        }
        // Older skipped entries may still hold their original active-phone guard.
        mongo.updateFirst(query(where("restaurantId").is(restaurant.id()).and("phone").is(normalized)
                        .and("status").is(SKIPPED).and("active").is(true)),
                new Update().set("active", false), QueueEntry.class);
        if (data.exists(restaurant.id(), where("phone").is(normalized).and("active").is(true), QueueEntry.class)) {
            throw Problem.conflict("An active entry already exists for this phone number.");
        }
        var token = Tokens.generate();
        var day = restaurant.settings().queuePolicy().businessDay(now);
        var counter = mongo.findAndModify(query(where("_id").is(restaurant.id() + ":" + day)), new Update().inc("value", 1L),
                FindAndModifyOptions.options().upsert(true).returnNew(true), Counter.class, "queue_counters");
        if (counter == null) throw new IllegalStateException("Queue counter failed");
        try {
            data.insert(new QueueEntry(null, restaurant.id(), counter.value(),
                    onlineDemo ? demoGroupName(counter.value()) : name.strip(), normalized, guests,
                    Tokens.digest(token), true, WAITING, now, null, null,
                    List.of(new QueueEntry.Action(WAITING, now, actor, "")), null, day));
        } catch (DuplicateKeyException exception) {
            throw Problem.conflict("An active queue entry already exists. Refresh and retry.");
        }
        live.queueChanged(restaurant.id());
        return new Registration(counter.value(), token);
    }

    public static String demoGroupName(long serial) {
        return "Demo group " + serial;
    }

    public static String demoContactCode(String storedPhone) {
        return storedPhone != null && storedPhone.startsWith(DEMO_CONTACT_PREFIX)
                && storedPhone.substring(DEMO_CONTACT_PREFIX.length()).matches("[0-9]{4}")
                ? storedPhone.substring(DEMO_CONTACT_PREFIX.length()) : "";
    }

    public RegistrationStatus registrationStatus(Restaurant restaurant, Instant now) {
        var capacity = restaurant.settings().queuePolicy().capacity();
        return registrationStatus(restaurant.settings(), now, capacity == null ? 0 : waitingCount(restaurant.id()));
    }

    public static RegistrationStatus registrationStatus(Restaurant.Settings settings, Instant now, long waiting) {
        var policy = settings.queuePolicy();
        if (settings.queuePaused()) return RegistrationStatus.PAUSED;
        if (!settings.queueOverride() && !policy.isOpen(now)) return RegistrationStatus.CLOSED;
        if (policy.capacity() != null && waiting >= policy.capacity()) return RegistrationStatus.FULL;
        return RegistrationStatus.OPEN;
    }

    private long waitingCount(String tenant) {
        return data.count(tenant, GroupSize.ALL.filter(), QueueEntry.class);
    }

    public enum RegistrationStatus {
        OPEN, PAUSED, CLOSED, FULL;

        public String message() {
            return "queue." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static String normalizePhone(String phone) {
        var digits = phone.replaceAll("[ ()-]", "");
        if (digits.matches("01[3-9][0-9]{8}")) digits = "+88" + digits;
        if (digits.matches("8801[3-9][0-9]{8}")) digits = "+" + digits;
        if (!digits.matches("\\+[1-9][0-9]{7,14}")) throw Problem.invalid("Enter a valid phone number.");
        return digits;
    }

    public QueueTracking queueTracking(String slug, String token) {
        var restaurant = tenants.publicRestaurant(slug);
        var entry = byToken(restaurant, token);
        var state = queueStatus(entry.status());
        Long position = state == WAITING ? 1 + data.count(restaurant.id(),
                new Criteria().andOperator(GroupSize.ALL.filter(), new Criteria().orOperator(
                        where("createdAt").lt(entry.createdAt()),
                        where("createdAt").is(entry.createdAt()).and("serial").lt(entry.serial()),
                        where("createdAt").is(entry.createdAt()).and("serial").is(entry.serial()).and("_id").lt(entry.id()))),
                QueueEntry.class) : null;
        var called = calledEntries(restaurant.id()).stream().map(QueueEntry::serial).toList();
        var now = Instant.now();
        var waitingSince = position == null ? null : entry.waitingSince();
        return new QueueTracking(entry.serial(), state, entry.guests(), position, called.isEmpty() ? null : called.get(0),
                called, entry.calledAt(), entry.callDeadline(restaurant.settings().graceSeconds()), waitingSince,
                waitingSince == null ? null : remainingWaitMinutes(restaurant.id(), waitingSince, now), entry.businessDay());
    }

    private Long remainingWaitMinutes(String tenant, Instant waitingSince, Instant now) {
        var cutoff = now.minus(Duration.ofDays(7));
        var recent = data.list(tenant, where("calledAt").gte(cutoff),
                Sort.by(Sort.Direction.DESC, "calledAt"), 75, QueueEntry.class);
        return estimateRemainingMinutes(recent, waitingSince, cutoff, now);
    }

    public static Long estimateRemainingMinutes(List<QueueEntry> recent, Instant waitingSince, Instant cutoff, Instant now) {
        var waits = new ArrayList<Long>();
        for (var entry : recent) {
            var start = entry.createdAt();
            var called = entry.history().stream().filter(action -> action.status() == CALLED).findFirst()
                    .map(QueueEntry.Action::at).orElse(null);
            if (start != null && called != null && !called.isBefore(cutoff) && !called.isAfter(now) && !called.isBefore(start)) {
                waits.add(Duration.between(start, called).toSeconds());
            }
        }
        if (waits.size() < 5) return null;
        waits.sort(null);
        long middle = (waits.get((waits.size() - 1) / 2) + waits.get(waits.size() / 2)) / 2;
        long elapsed = Math.max(0, Duration.between(waitingSince, now).toSeconds());
        return Math.max(0, (middle - elapsed + 59) / 60);
    }

    public Workspace workspace(boolean history) {
        return workspace(history, GroupSize.ALL);
    }

    public Workspace workspace(boolean history, GroupSize groupSize) {
        var restaurant = tenants.queueStaff(OPERATORS);
        var terminal = history ? QUEUE_HISTORY : Set.of(COMPLETED, SEATED);
        var completed = data.list(restaurant.id(), where("status").in(terminal),
                Sort.by(Sort.Direction.DESC, "createdAt", "serial"), history ? 250 : 15, QueueEntry.class);
        if (history) return new Workspace(restaurant, List.of(), List.of(), completed, 0);
        var entries = data.list(restaurant.id(), groupSize.filter(), FIFO, 250, QueueEntry.class);
        return new Workspace(restaurant, entries, calledEntries(restaurant.id()), completed,
                waitingCount(restaurant.id()));
    }

    @Transactional
    public void settings(String name, String description, String contact, Integer graceSeconds) {
        var restaurant = tenants.queueStaff(Role.OWNER, Role.MANAGER);
        tenants.lock(restaurant);
        var updates = new Update().set("name", name.strip())
                .set("settings.description", description.strip()).set("settings.contact", contact.strip());
        if (graceSeconds != null) updates.set("settings.graceSeconds", graceSeconds);
        mongo.updateFirst(query(where("_id").is(restaurant.id())), updates, Restaurant.class);
        live.queueChanged(restaurant.id());
    }

    @Transactional
    public void voiceSettings(Restaurant.VoiceSettings voice) {
        if (!Restaurant.VoiceSettings.INTERVALS.contains(voice.interval())) {
            throw Problem.invalid("Select a supported announcement interval.");
        }
        var restaurant = tenants.queueStaff(Role.OWNER, Role.MANAGER);
        tenants.lock(restaurant);
        saveVoiceSettings(restaurant, voice);
    }

    @Transactional
    public void voiceEnabled(boolean enabled) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        var voice = restaurant.settings().voice();
        if (voice.enabled() == enabled) return;
        saveVoiceSettings(restaurant, voice.withEnabled(enabled));
    }

    @Transactional
    public void queuePolicy(QueuePolicy policy) {
        if (policy.opensAt().isEmpty() != policy.closesAt().isEmpty()) {
            throw Problem.invalid("queue.hoursPair");
        }
        var restaurant = tenants.queueStaff(Role.OWNER, Role.MANAGER);
        tenants.lock(restaurant);
        mongo.updateFirst(query(where("_id").is(restaurant.id())),
                new Update().set("settings.queuePolicy", policy), Restaurant.class);
        live.queueChanged(restaurant.id());
    }

    private void saveVoiceSettings(Restaurant restaurant, Restaurant.VoiceSettings voice) {
        var update = new Update().set("settings.voice", voice);
        var changedAt = voice.enabled() != restaurant.settings().voice().enabled()
                ? Instant.ofEpochMilli(Math.max(Instant.now().toEpochMilli(), voiceRevision(restaurant) + 1)) : null;
        if (changedAt != null) update.set("settings.voiceChangedAt", changedAt);
        mongo.updateFirst(query(where("_id").is(restaurant.id())), update, Restaurant.class);
        if (changedAt == null) live.queueChanged(restaurant.id());
        else live.voiceChanged(restaurant.id(), voice.enabled(), changedAt.toEpochMilli());
    }

    private List<QueueEntry> calledEntries(String tenant) {
        return data.list(tenant, where("status").is(CALLED).and("active").is(true), FIFO, 0, QueueEntry.class);
    }

    private List<QueueEntry> upcomingEntries(String tenant, int limit) {
        return data.list(tenant, GroupSize.ALL.filter(), FIFO, limit, QueueEntry.class);
    }

    @Transactional(readOnly = true)
    public void announceQueue(VoiceAction action) {
        var restaurant = tenants.queueStaff(OPERATORS);
        if (!restaurant.settings().voice().enabled()) throw Problem.conflict("Voice announcements are off.");
        var called = action == VoiceAction.UPCOMING ? List.<Long>of()
                : calledEntries(restaurant.id()).stream().map(QueueEntry::serial).toList();
        var upcoming = action == VoiceAction.RECALL_ALL ? List.<Long>of()
                : upcomingEntries(restaurant.id(), restaurant.settings().voice().upcomingCount())
                        .stream().map(QueueEntry::serial).toList();
        if ((action != VoiceAction.UPCOMING && called.isEmpty()) ||
                (action != VoiceAction.RECALL_ALL && upcoming.isEmpty())) {
            throw Problem.conflict("The queue changed. Refresh before announcing.");
        }
        live.queueAnnounced(restaurant.id(), called, upcoming, voiceRevision(restaurant));
    }

    public enum VoiceAction { RECALL_ALL, UPCOMING, BOTH }

    public enum GroupSize {
        ALL(0, 0), ONE_TWO(1, 2), THREE_FOUR(3, 4), FIVE_SIX(5, 6), SEVEN_PLUS(7, 0);

        private final int min;
        private final int max;

        GroupSize(int min, int max) {
            this.min = min;
            this.max = max;
        }

        public Criteria filter() {
            var waiting = where("active").is(true).and("status").in(QUEUE_WAITING);
            if (this == ALL) return waiting;
            var guests = waiting.and("guests").gte(min);
            if (max > 0) guests.lte(max);
            return guests;
        }
    }

    public static QueueEntry.Status queueStatus(QueueEntry.Status state) {
        return switch (state) {
            case CHECKED_IN -> WAITING;
            case SEATED -> COMPLETED;
            case NO_SHOW -> SKIPPED;
            default -> state;
        };
    }

    private QueueEntry byToken(Restaurant restaurant, String token) {
        return data.one(restaurant.id(), where("trackingHash").is(Tokens.digest(token)), QueueEntry.class)
                .orElseThrow(Problem::missing);
    }

    public Display display(String slug) {
        var restaurant = tenants.publicRestaurant(slug);
        var calledEntries = calledEntries(restaurant.id());
        var changedAt = restaurant.settings().voiceChangedAt();
        var called = calledEntries.stream().map(QueueEntry::serial).toList();
        var calls = calledEntries.stream().map(entry -> {
            long sequence = entry.history().stream().filter(action -> action.status() == CALLED).count();
            long beforeToggle = changedAt == null ? 0 : entry.history().stream()
                    .filter(action -> action.status() == CALLED && !action.at().isAfter(changedAt)).count();
            long priorCalls = Math.max(beforeToggle, sequence - entry.callsSinceWaiting());
            return new DisplayCall(Long.toString(entry.serial()), sequence, priorCalls, entry.businessDay());
        }).toList();
        var next = upcomingEntries(restaurant.id(), 10);
        var upcoming = next.stream().map(QueueEntry::serial).toList();
        var now = Instant.now();
        return new Display(restaurant.displayName(), restaurant.settings().queuePaused(), called, upcoming,
                calls, upcoming.stream().map(Object::toString).toList(), restaurant.settings().voice(),
                voiceRevision(restaurant), registrationStatus(restaurant, now),
                restaurant.settings().queuePolicy().businessDay(now), next.stream().map(entry ->
                new DisplayNumber(Long.toString(entry.serial()), entry.businessDay())).toList());
    }

    private long voiceRevision(Restaurant restaurant) {
        var changedAt = restaurant.settings().voiceChangedAt();
        return changedAt == null ? 0 : changedAt.toEpochMilli();
    }

    @Transactional
    public void pause(boolean paused) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        mongo.updateFirst(query(where("_id").is(restaurant.id())),
                new Update().set("settings.queuePaused", paused), Restaurant.class);
        live.queueChanged(restaurant.id());
    }

    @Transactional
    public void queueOverride(boolean enabled) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        mongo.updateFirst(query(where("_id").is(restaurant.id())),
                new Update().set("settings.queueOverride", enabled), Restaurant.class);
        live.queueChanged(restaurant.id());
    }

    @Transactional
    public void callNext() {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        if (!callWaiting(restaurant, staff.require(OPERATORS).id())) {
            throw Problem.conflict("There are no waiting groups.");
        }
    }

    @Transactional
    public void callSelected(List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 50 || new HashSet<>(ids).size() != ids.size()) {
            throw Problem.invalid("Select between 1 and 50 different waiting serials.");
        }
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        var selected = ids.stream().map(id -> data.get(restaurant.id(), id, QueueEntry.class)).toList();
        if (selected.stream().anyMatch(entry -> !entry.active() || !QUEUE_WAITING.contains(entry.status()))) {
            throw Problem.conflict("A selected serial is no longer waiting.");
        }
        callEntries(restaurant, selected, staff.require(OPERATORS).id(), "");
    }

    @Transactional
    public void recall(String id, Long version) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        var entry = data.get(restaurant.id(), id, QueueEntry.class);
        if (version == null || !Objects.equals(entry.version(), version) || entry.status() != CALLED || !entry.active()) {
            throw Problem.conflict("The call has changed. Refresh before recalling this serial.");
        }
        callEntries(restaurant, List.of(entry), staff.require(OPERATORS).id(), "Recall");
    }

    @Transactional
    public void restore(String id, Long version) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        var entry = data.get(restaurant.id(), id, QueueEntry.class);
        if (version == null || !Objects.equals(entry.version(), version) || queueStatus(entry.status()) != SKIPPED) {
            throw Problem.conflict("This skipped serial has changed. Refresh before restoring it.");
        }
        var capacity = restaurant.settings().queuePolicy().capacity();
        if (capacity != null && waitingCount(restaurant.id()) >= capacity) {
            throw Problem.conflict(RegistrationStatus.FULL.message());
        }
        var phone = normalizePhone(entry.phone());
        if (data.exists(restaurant.id(), where("active").is(true).and("_id").ne(entry.id())
                .and("phone").in(List.of(phone, entry.phone())), QueueEntry.class)) {
            throw Problem.conflict("Another active entry already uses this phone number.");
        }
        try {
            transition(entry, WAITING, staff.require(OPERATORS).id(), "Restored");
        } catch (DuplicateKeyException exception) {
            throw Problem.conflict("Another active entry already uses this phone number.");
        }
    }

    @Transactional
    public void staffAction(String id, QueueEntry.Status status, String reason) {
        var restaurant = tenants.queueStaff(OPERATORS);
        if (status != COMPLETED && status != SKIPPED && status != CANCELLED) throw Problem.denied();
        tenants.lock(restaurant);
        transition(data.get(restaurant.id(), id, QueueEntry.class), status, staff.require(OPERATORS).id(), reason);
    }

    @Transactional
    public void completeAndCallNext(String id) {
        var restaurant = tenants.queueStaff(OPERATORS);
        tenants.lock(restaurant);
        var entry = data.get(restaurant.id(), id, QueueEntry.class);
        var actor = staff.require(OPERATORS).id();
        transition(entry, COMPLETED, actor, "");
        callWaiting(restaurant, actor);
    }

    private boolean callWaiting(Restaurant restaurant, String actor) {
        var waiting = upcomingEntries(restaurant.id(), 1);
        if (waiting.isEmpty()) return false;
        callEntries(restaurant, waiting, actor, "");
        return true;
    }

    private void callEntries(Restaurant restaurant, List<QueueEntry> entries, String actor, String reason) {
        var calledAt = Instant.now();
        var deadline = calledAt.plusSeconds(restaurant.settings().graceSeconds());
        for (var entry : entries) saveTransition(entry, CALLED, actor, reason, calledAt, deadline);
        live.queueCalled(restaurant.id(), entries.stream().map(QueueEntry::serial).toList(), "Recall".equals(reason));
    }

    @Transactional
    public void customerAction(String slug, String token, QueueEntry.Status status) {
        if (status != CANCELLED) throw Problem.denied();
        var restaurant = tenants.publicRestaurant(slug);
        tenants.lock(restaurant);
        transition(byToken(restaurant, token), status, "customer", "");
    }

    private void transition(QueueEntry entry, QueueEntry.Status next, String actor, String reason) {
        saveTransition(entry, next, actor, reason, Instant.now(), null);
        if (next == CALLED) live.queueCalled(entry.restaurantId(), List.of(entry.serial()), entry.status() == CALLED);
        else live.queueChanged(entry.restaurantId());
    }

    private void saveTransition(QueueEntry entry, QueueEntry.Status next, String actor, String reason,
                                Instant now, Instant callDeadline) {
        if ((!entry.active() && next != WAITING) || !queueAllowed(entry.status(), next)) {
            throw Problem.conflict("This queue status change is unavailable.");
        }
        var history = new ArrayList<>(entry.history());
        history.add(new QueueEntry.Action(next, now, actor, reason, callDeadline));
        data.save(new QueueEntry(entry.id(), entry.restaurantId(), entry.serial(), entry.name(),
                next == WAITING ? normalizePhone(entry.phone()) : entry.phone(),
                entry.guests(), entry.trackingHash(), next == WAITING || next == CALLED, next, entry.createdAt(),
                next == CALLED ? now : next == WAITING ? null : entry.calledAt(), next == WAITING ? null : entry.checkedInAt(),
                history, entry.version(), entry.businessDay()));
    }

    public static boolean queueAllowed(QueueEntry.Status current, QueueEntry.Status next) {
        return switch (queueStatus(current)) {
            case WAITING -> next == CALLED || next == SKIPPED || next == CANCELLED;
            case CALLED -> next == CALLED || next == COMPLETED || next == SKIPPED || next == CANCELLED;
            case SKIPPED -> next == WAITING;
            default -> false;
        };
    }

    private record Counter(@org.springframework.data.annotation.Id String id, long value) {}
    public record Registration(long serial, String token) {}
    public record Workspace(Restaurant restaurant, List<QueueEntry> entries, List<QueueEntry> called,
                            List<QueueEntry> completed, long waiting) {}
    public record QueueTracking(long serial, QueueEntry.Status status, int guests, Long position, Long called,
                                List<Long> calledSerials, Instant calledAt, Instant callDeadline, Instant waitingSince,
                                Long estimatedWaitMinutes, String businessDay) {}
    public record DisplayCall(String serial, long sequence, long priorCalls, String businessDay) {}
    public record DisplayNumber(String serial, String businessDay) {}
    public record Display(String restaurant, boolean paused, List<Long> called, List<Long> upcoming,
                          List<DisplayCall> calls, List<String> upcomingSerials, Restaurant.VoiceSettings voice,
                          long voiceRevision, RegistrationStatus registrationStatus, String businessDay,
                          List<DisplayNumber> upcomingNumbers) {}
}
