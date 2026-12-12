package com.dineflex.dineflex;

import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.service.Tenants;
import com.dineflex.dineflex.utility.QrCodes;
import com.mongodb.MongoTimeoutException;
import com.mongodb.client.MongoDatabase;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.initialize=false", "app.base-url=https://durbin.example.test",
        "spring.mongodb.uri=mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=1000",
        "logging.level.org.mongodb.driver.cluster=OFF"
})
@ActiveProfiles("production")
class DeploymentTests {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort int port;
    @MockitoBean Tenants tenants;
    @MockitoSpyBean MongoTemplate mongo;

    @Test
    void readinessChecksMongoAndPublishesOnlyStatus() throws Exception {
        var database = mock(MongoDatabase.class);
        doReturn(database).when(mongo).getDb();
        when(database.withTimeout(2, TimeUnit.SECONDS)).thenReturn(database);
        when(database.runCommand(any(Bson.class))).thenReturn(new Document("ok", 1))
                .thenThrow(new MongoTimeoutException("internal database details"));
        var request = HttpRequest.newBuilder(endpoint("/health")).timeout(Duration.ofSeconds(5)).build();
        var ready = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, ready.statusCode());
        assertEquals("{\"status\":\"UP\"}", ready.body());
        var unavailable = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(503, unavailable.statusCode());
        assertEquals("{\"status\":\"DOWN\"}", unavailable.body());
    }

    @Test
    void productionAcceptsSameOriginTvUpgradeThroughTlsProxyAndServesAudio() throws Exception {
        when(tenants.publicRestaurant("durbin")).thenReturn(new Restaurant("tenant", "durbin", "Durbin Bangla",
                true, Restaurant.Settings.defaults("Asia/Dhaka"), 0L));
        var webSocket = URI.create("ws://127.0.0.1:" + port + "/live?slug=durbin&view=tv");
        var socket = proxyUpgrade("https://durbin.example.test")
                .buildAsync(webSocket, new WebSocket.Listener() {}).get(5, TimeUnit.SECONDS);
        socket.abort();

        var rejection = assertThrows(ExecutionException.class, () -> proxyUpgrade("https://other.example.test")
                .buildAsync(webSocket, new WebSocket.Listener() {}).get(5, TimeUnit.SECONDS));
        assertEquals(403, assertInstanceOf(WebSocketHandshakeException.class, rejection.getCause())
                .getResponse().statusCode());

        var audio = http.send(HttpRequest.newBuilder(endpoint("/assets/audio/bn-approved/bn-number-015.mp3")).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, audio.statusCode());
        assertTrue(audio.headers().firstValue("Content-Type").orElse("").startsWith("audio/"));
        assertTrue(audio.body().length > 1000);
        assertTrue(audio.headers().firstValue("Content-Security-Policy").orElse("").contains("wss://durbin.example.test"));
    }

    @Test
    void productionRejectsLocalOrNonHttpsQrOrigins() {
        var production = new MockEnvironment();
        production.setActiveProfiles("production");
        assertThrows(IllegalArgumentException.class, () -> new QrCodes("http://durbin.example.test", production));
        assertThrows(IllegalArgumentException.class, () -> new QrCodes("https://localhost", production));
        assertEquals("https://durbin.example.test/r/durbin/queue",
                new QrCodes("https://durbin.example.test/", production).url("/r/durbin/queue"));
    }

    private URI endpoint(String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private WebSocket.Builder proxyUpgrade(String origin) {
        return http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).header("Origin", origin)
                .header("X-Forwarded-Proto", "https").header("X-Forwarded-Host", "durbin.example.test")
                .header("X-Forwarded-Port", "443");
    }
}
