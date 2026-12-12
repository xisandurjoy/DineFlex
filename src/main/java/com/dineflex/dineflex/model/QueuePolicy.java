package com.dineflex.dineflex.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

public record QueuePolicy(String resetTime, String opensAt, String closesAt, Integer capacity) {
    public static final ZoneId ZONE = ZoneId.of("Asia/Dhaka");

    public static QueuePolicy defaults() {
        return new QueuePolicy("00:00", "", "", null);
    }

    public String businessDay(Instant now) {
        var local = now.atZone(ZONE);
        var day = local.toLocalDate();
        return (local.toLocalTime().isBefore(LocalTime.parse(resetTime)) ? day.minusDays(1) : day).toString();
    }

    public Instant startOfDay(LocalDate date) {
        return date.atTime(LocalTime.parse(resetTime)).atZone(ZONE).toInstant();
    }

    public boolean isOpen(Instant now) {
        if (opensAt.isEmpty() || opensAt.equals(closesAt)) return true;
        var time = now.atZone(ZONE).toLocalTime();
        var start = LocalTime.parse(opensAt);
        var end = LocalTime.parse(closesAt);
        return start.isBefore(end) ? !time.isBefore(start) && time.isBefore(end)
                : !time.isBefore(start) || time.isBefore(end);
    }
}
