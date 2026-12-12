package com.dineflex.dineflex.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.List;

@Document("queue_entries")
public record QueueEntry(@Id String id, String restaurantId, long serial, String name, String phone,
                         int guests, String trackingHash, boolean active, Status status, Instant createdAt,
                         Instant calledAt, Instant checkedInAt, List<Action> history, @Version Long version,
                         String businessDay) {
    public QueueEntry(String id, String restaurantId, long serial, String name, String phone, int guests,
                      String trackingHash, boolean active, Status status, Instant createdAt, Instant calledAt,
                      Instant checkedInAt, List<Action> history, Long version) {
        this(id, restaurantId, serial, name, phone, guests, trackingHash, active, status, createdAt,
                calledAt, checkedInAt, history, version, null);
    }

    public enum Status { WAITING, CALLED, COMPLETED, CHECKED_IN, SEATED, SKIPPED, NO_SHOW, CANCELLED }

    public Instant waitingSince() {
        for (int index = history.size() - 1; index >= 0; index--) {
            var action = history.get(index);
            if (action.status() == Status.WAITING) return action.at();
        }
        return createdAt;
    }

    public long callsSinceWaiting() {
        long count = 0;
        for (int index = history.size() - 1; index >= 0; index--) {
            var status = history.get(index).status();
            if (status == Status.WAITING) break;
            if (status == Status.CALLED) count++;
        }
        return count;
    }

    public Instant callDeadline(int fallbackGraceSeconds) {
        if (status != Status.CALLED || calledAt == null) return null;
        var latest = history.isEmpty() ? null : history.get(history.size() - 1);
        return latest != null && latest.callDeadline() != null ? latest.callDeadline() : calledAt.plusSeconds(fallbackGraceSeconds);
    }

    public record Action(Status status, Instant at, String actor, String reason, Instant callDeadline) {
        public Action(Status status, Instant at, String actor, String reason) {
            this(status, at, actor, reason, null);
        }
    }
}
