package com.dineflex.dineflex.websocket;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.json.JsonMapper;

@Component
public class LiveUpdates extends TextWebSocketHandler {
    private final Set<WebSocketSession> sessions = ConcurrentHashMap.newKeySet();
    private final ApplicationEventPublisher events;
    private final JsonMapper json;

    public LiveUpdates(ApplicationEventPublisher events, JsonMapper json) {
        this.events = events;
        this.json = json;
    }

    public void queueChanged(String tenantId) {
        events.publishEvent(new Changed(tenantId, null));
    }

    public void queueCalled(String tenantId, List<Long> serials, boolean recall) {
        var announcement = new Announcement(recall ? "queue-recall" : "queue-call", UUID.randomUUID().toString(),
                serials.stream().map(Object::toString).toList());
        events.publishEvent(new Changed(tenantId, announcement));
    }

    public void voiceChanged(String tenantId, boolean enabled, long revision) {
        events.publishEvent(new Changed(tenantId, new VoiceGate("queue-voice", enabled, revision)));
    }

    public void queueAnnounced(String tenantId, List<Long> called, List<Long> upcoming, long revision) {
        events.publishEvent(new Changed(tenantId, new ManualAnnouncement("queue-announce", UUID.randomUUID().toString(),
                called.stream().map(Object::toString).toList(), upcoming.stream().map(Object::toString).toList(), revision)));
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (sessions.size() >= 1000) {
            session.close(CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        sessions.add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
    }

    @TransactionalEventListener
    public void refresh(Changed changed) {
        var voice = changed.announcement() == null ? null : new TextMessage(json.writeValueAsString(changed.announcement()));
        boolean manual = changed.announcement() instanceof ManualAnnouncement;
        boolean gate = changed.announcement() instanceof VoiceGate;
        for (var session : sessions) {
            if (!changed.tenantId().equals(session.getAttributes().get("tenantId"))) continue;
            var view = session.getAttributes().get("view");
            if (!"staff".equals(view) && !"queue".equals(view) && !"tv".equals(view)) continue;
            if (manual && !"tv".equals(view)) continue;
            synchronized (session) {
                try {
                    if (session.isOpen()) {
                        if (!manual && !gate) session.sendMessage(new TextMessage("refresh"));
                        if (voice != null && "tv".equals(view)) session.sendMessage(voice);
                        if (gate) session.sendMessage(new TextMessage("refresh"));
                    }
                } catch (IOException | IllegalStateException failure) {
                    sessions.remove(session);
                    try {
                        session.close(CloseStatus.SERVER_ERROR);
                    } catch (IOException ignored) {
                        // The transport has already failed.
                    }
                }
            }
        }
    }

    public record Changed(String tenantId, VoiceAnnouncement announcement) {}
    public sealed interface VoiceAnnouncement permits Announcement, ManualAnnouncement, VoiceGate {}
    public record Announcement(String type, String id, List<String> serials) implements VoiceAnnouncement {}
    public record ManualAnnouncement(String type, String id, List<String> called,
                                     List<String> upcoming, long revision) implements VoiceAnnouncement {}
    public record VoiceGate(String type, boolean enabled, long revision) implements VoiceAnnouncement {}
}
