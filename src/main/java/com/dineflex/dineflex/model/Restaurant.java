package com.dineflex.dineflex.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Document("restaurants")
public record Restaurant(@Id String id, String slug, String name, boolean active, Settings settings, @Version Long version) {
    public static final String DEMO_SLUG = "demo-riverstone";
    public static final String DURBIN_BANGLA = "Durbin Bangla";

    public String displayName() {
        return DEMO_SLUG.equals(slug) && "Riverstone Bistro".equals(name) ? DURBIN_BANGLA : name;
    }
    public record Settings(String description, String contact, String zone, boolean queuePaused, int graceSeconds,
                           VoiceSettings voice, Instant voiceChangedAt, QueuePolicy queuePolicy, Boolean queueOverride) {
        public Settings {
            if (voice == null) voice = VoiceSettings.defaults();
            if (queuePolicy == null) queuePolicy = QueuePolicy.defaults();
            queueOverride = Boolean.TRUE.equals(queueOverride);
        }

        public Settings(String description, String contact, String zone, boolean queuePaused, int graceSeconds,
                        VoiceSettings voice, Instant voiceChangedAt) {
            this(description, contact, zone, queuePaused, graceSeconds, voice, voiceChangedAt, null, false);
        }

        public static Settings defaults(String zone) {
            return new Settings("", "", zone, false, 180, VoiceSettings.defaults(), null);
        }
    }

    public record VoiceSettings(boolean enabled, String language, int count, boolean untilResolved, int interval,
                                boolean upcoming, int upcomingCount, int volume, int speed, boolean chime) {
        public static final java.util.List<Integer> INTERVALS = java.util.List.of(10, 15, 30, 45, 60, 120);

        public static VoiceSettings defaults() {
            return new VoiceSettings(true, "bn", 3, false, 30, true, 2, 80, 90, true);
        }

        public VoiceSettings withEnabled(boolean value) {
            return new VoiceSettings(value, language, count, untilResolved, interval, upcoming,
                    upcomingCount, volume, speed, chime);
        }
    }
}
