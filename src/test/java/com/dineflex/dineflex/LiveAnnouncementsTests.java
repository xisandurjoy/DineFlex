package com.dineflex.dineflex;

import com.dineflex.dineflex.websocket.LiveUpdates;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiveAnnouncementsTests {
    @Test
    void sendsOnlySerialsToTheMatchingTvAndDoesNotReplayOnReconnect() throws Exception {
        var publisher = mock(ApplicationEventPublisher.class);
        var mapper = new JsonMapper();
        var live = new LiveUpdates(publisher, mapper);
        var tv = connect(live, "first", "tv");
        var guest = connect(live, "first", "queue");
        var otherTv = connect(live, "second", "tv");
        live.queueCalled("first", List.of(15L, 16L), false);
        var event = ArgumentCaptor.forClass(LiveUpdates.Changed.class);
        verify(publisher).publishEvent(event.capture());
        verifyNoInteractionsWithMessages(tv);
        live.refresh(event.getValue());

        var frames = ArgumentCaptor.forClass(TextMessage.class);
        verify(tv, times(2)).sendMessage(frames.capture());
        assertEquals("refresh", frames.getAllValues().get(0).getPayload());
        var call = mapper.readTree(frames.getValue().getPayload());
        assertEquals("queue-call", call.path("type").asText());
        assertEquals("15", call.path("serials").get(0).asText());
        assertEquals("16", call.path("serials").get(1).asText());
        assertEquals(3, call.size());
        verify(guest).sendMessage(new TextMessage("refresh"));
        verifyNoInteractionsWithMessages(otherTv);

        live.afterConnectionClosed(tv, CloseStatus.NORMAL);
        var reconnected = connect(live, "first", "tv");
        verifyNoInteractionsWithMessages(reconnected);
        live.queueCalled("first", List.of(15L), true);
        verify(publisher, times(2)).publishEvent(event.capture());
        live.refresh(event.getValue());
        verify(reconnected, times(2)).sendMessage(frames.capture());
        var recall = mapper.readTree(frames.getValue().getPayload());
        assertEquals("queue-recall", recall.path("type").asText());
        assertEquals("15", recall.path("serials").get(0).asText());
        assertNotEquals(call.path("id").asText(), recall.path("id").asText());
        verifyNoInteractionsWithMessages(otherTv);
    }

    private WebSocketSession connect(LiveUpdates live, String tenant, String view) throws Exception {
        var socket = mock(WebSocketSession.class);
        when(socket.getAttributes()).thenReturn(Map.of("tenantId", tenant, "view", view));
        when(socket.isOpen()).thenReturn(true);
        live.afterConnectionEstablished(socket);
        return socket;
    }

    @Test
    void sendsVoiceGateBeforeRefreshToMatchingTvOnly() throws Exception {
        var publisher = mock(ApplicationEventPublisher.class);
        var mapper = new JsonMapper();
        var live = new LiveUpdates(publisher, mapper);
        var tv = connect(live, "first", "tv");
        var staff = connect(live, "first", "staff");
        var other = connect(live, "second", "tv");
        live.voiceChanged("first", false, 123);
        var event = ArgumentCaptor.forClass(LiveUpdates.Changed.class);
        verify(publisher).publishEvent(event.capture());
        live.refresh(event.getValue());
        var frames = ArgumentCaptor.forClass(TextMessage.class);
        verify(tv, times(2)).sendMessage(frames.capture());
        var gate = mapper.readTree(frames.getAllValues().get(0).getPayload());
        assertEquals("queue-voice", gate.path("type").asText());
        assertFalse(gate.path("enabled").asBoolean());
        assertEquals(123, gate.path("revision").asLong());
        assertEquals("refresh", frames.getValue().getPayload());
        verify(staff).sendMessage(new TextMessage("refresh"));
        verifyNoInteractionsWithMessages(other);
    }

    @Test
    void sendsManualGroupsInOneFrameOnlyToTheMatchingTv() throws Exception {
        var publisher = mock(ApplicationEventPublisher.class);
        var mapper = new JsonMapper();
        var live = new LiveUpdates(publisher, mapper);
        var tv = connect(live, "first", "tv");
        var staff = connect(live, "first", "staff");
        var other = connect(live, "second", "tv");
        live.queueAnnounced("first", List.of(15L, 16L), List.of(17L, 18L), 0);
        var event = ArgumentCaptor.forClass(LiveUpdates.Changed.class);
        verify(publisher).publishEvent(event.capture());
        live.refresh(event.getValue());
        var frame = ArgumentCaptor.forClass(TextMessage.class);
        verify(tv).sendMessage(frame.capture());
        var announcement = mapper.readTree(frame.getValue().getPayload());
        assertEquals("queue-announce", announcement.path("type").asText());
        assertEquals("[\"15\",\"16\"]", announcement.path("called").toString());
        assertEquals("[\"17\",\"18\"]", announcement.path("upcoming").toString());
        verifyNoInteractionsWithMessages(staff);
        verifyNoInteractionsWithMessages(other);
    }

    private void verifyNoInteractionsWithMessages(WebSocketSession socket) throws Exception {
        verify(socket, never()).sendMessage(any());
    }
}
