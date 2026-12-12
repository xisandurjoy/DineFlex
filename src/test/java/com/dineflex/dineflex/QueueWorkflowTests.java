package com.dineflex.dineflex;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.model.Staff;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.repository.StaffRepository;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.utility.Tokens;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "DINEFLEX_TEST_MONGODB_URI", matches = ".+")
class QueueWorkflowTests {
    private static final String SLUG = "demo-riverstone";
    private static final String JOIN = "/r/" + SLUG + "/queue";
    private static final String PASSWORD = Tokens.generate();
    private static final String DATABASE = "dineflex_queue_it_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry settings) {
        settings.add("spring.mongodb.uri", () -> System.getenv("DINEFLEX_TEST_MONGODB_URI"));
        settings.add("spring.mongodb.database", () -> DATABASE);
        settings.add("app.demo.seed", () -> "true");
        settings.add("APP_DEMO_EMAIL", () -> "owner@demo.dineflex.test");
        settings.add("APP_DEMO_PASSWORD", () -> PASSWORD);
        settings.add("app.base-url", () -> "http://localhost:8080");
    }

    @Autowired MockMvc mvc;
    @Autowired RestaurantRepository restaurants;
    @Autowired StaffRepository staff;
    @Autowired PasswordEncoder passwords;
    @Autowired TenantData data;
    @Autowired org.springframework.data.mongodb.core.MongoTemplate mongo;

    @Test
    void dailySerialsRestartWithOlderWaitingEntriesAndEnforceCapacity() throws Exception {
        String slug = "daily-" + UUID.randomUUID();
        var policy = new QueuePolicy("00:00", "", "", 2);
        var settings = new Restaurant.Settings("", "", "Asia/Dhaka", false, 180,
                Restaurant.VoiceSettings.defaults(), null, policy, false);
        var restaurant = restaurants.insert(new Restaurant(null, slug, "Daily queue", true, settings, null));
        var oldDate = Instant.now().minusSeconds(86400);
        var oldToken = Tokens.generate();
        data.insert(new QueueEntry(null, restaurant.id(), 1, "Earlier visitor", "+8801600000001", 1,
                Tokens.digest(oldToken), true, QueueEntry.Status.WAITING, oldDate, null, null,
                List.of(new QueueEntry.Action(QueueEntry.Status.WAITING, oldDate, "fixture", "")), null,
                policy.businessDay(oldDate)));

        String join = "/r/" + slug + "/queue";
        var guest = new MockHttpSession();
        String todayLink = action(guest, join, join, Map.of("name", "New visitor", "phone", "01700000001", "guests", "2"),
                302).getResponse().getRedirectedUrl();
        var today = trackingValue(guest, todayLink);
        var earlier = trackingValue(guest, "/r/" + slug + "/track/" + oldToken);
        assertEquals(1L, today.serial());
        assertEquals(1L, earlier.serial());
        assertNotEquals(earlier.businessDay(), today.businessDay());
        assertEquals(2L, today.position());
        assertEquals(1L, earlier.position());
        assertTrue(page(guest, join).getResponse().getContentAsString().contains("The waiting queue is full."));
        action(guest, join, join, Map.of("name", "Third visitor", "phone", "01800000001", "guests", "2"), 409);
    }

    @Test
    void restaurantCanRunTheWholeQueueWithNoSubscriptionOrTables() throws Exception {
        var first = restaurants.findBySlug(SLUG).orElseThrow();
        assertFalse(mongo.collectionExists("subscription_plans"));
        var owner = login("owner@demo.dineflex.test");
        var receptionist = login("receptionist@demo.dineflex.test");
        var second = restaurants.insert(new Restaurant(null, "other-queue", "Other restaurant", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), null));
        staff.insert(new Staff(null, second.id(), "other@example.test", "Other owner", passwords.encode(PASSWORD),
                Role.OWNER, true, Set.of(), null));
        var other = login("other@example.test");

        for (String path : List.of("/ops/tables", "/ops/tables/open", "/ops/menu", "/ops/kitchen", "/ops/billing",
                "/ops/staff", "/platform", "/r/" + SLUG + "/menu", "/api/public/" + SLUG + "/orders/token",
                "/ops/qr/table.png", "/r/" + SLUG + "/track/token/check-in")) {
            mvc.perform(get(path).servletPath(path).session(owner)).andExpect(status().isForbidden());
        }
        var queuePage = page(owner, "/ops/queue").getResponse().getContentAsString();
        var nav = java.util.regex.Pattern.compile("<nav[^>]*>(.*?)</nav>", java.util.regex.Pattern.DOTALL).matcher(queuePage);
        assertTrue(nav.find());
        var links = java.util.regex.Pattern.compile("href=\"([^\"]+)\"").matcher(nav.group(1));
        assertEquals(List.of("/ops/queue", "/ops/qr", "/ops/tv", "/ops/history", "/ops/reports", "/ops/settings"),
                links.results().map(link -> link.group(1)).toList());
        action(owner, "/ops/queue", "/ops/tables", Map.of(), 403);
        action(owner, "/ops/queue", "/ops/tables/id/status", Map.of(), 403);
        assertTrue(mvc.perform(get("/ops/queue").servletPath("/ops/queue").param("lang", "bn").session(owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().contains("সিরিয়াল"));
        mvc.perform(get("/ops").servletPath("/ops").param("lang", "en").session(owner)).andExpect(redirectedUrl("/ops/queue"));
        page(owner, "/ops/qr");
        String qrPath = "/ops/qr/queue.png";
        var qrResponse = mvc.perform(get(qrPath).servletPath(qrPath).session(owner))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png")).andReturn().getResponse();
        try (var png = new ByteArrayInputStream(qrResponse.getContentAsByteArray())) {
            var image = ImageIO.read(png);
            int width = image.getWidth();
            int height = image.getHeight();
            var pixels = image.getRGB(0, 0, width, height, null, 0, width);
            var binary = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
            assertEquals("http://localhost:8080" + JOIN, new MultiFormatReader().decode(binary).getText());
        }

        var guest = new MockHttpSession();
        var contact = Map.of("name", "Private Visitor", "phone", "01700000001", "guests", "2");
        var tracking = action(guest, JOIN, JOIN, contact, 302).getResponse().getRedirectedUrl();
        var staffQueue = "/ops/queue";
        var secondTracking = (String) action(receptionist, staffQueue, staffQueue,
                Map.of("name", "Second Visitor", "phone", "01800000001", "guests", "2"), 302).getFlashMap().get("privateLink");
        action(guest, JOIN, JOIN, Map.of("name", "Duplicate", "phone", "+8801700000001", "guests", "1"), 409);
        action(receptionist, staffQueue, staffQueue,
                Map.of("name", "Duplicate", "phone", "+8801700000001", "guests", "1"), 409);
        assertEquals(2L, trackingValue(guest, secondTracking).position());
        assertEquals(2L, trackingValue(guest, secondTracking).serial());
        assertTrue(page(receptionist, staffQueue).getResponse().getContentAsString().contains("Second Visitor"));
        assertTrue(page(guest, "/r/" + SLUG + "/tv").getResponse().getContentAsString().contains("#2"));

        mvc.perform(post("/ops/queue/next").servletPath("/ops/queue/next").session(receptionist)).andExpect(status().isForbidden());
        action(receptionist, "/ops/queue", "/ops/queue/next", Map.of(), 302);
        assertEquals(1L, trackingValue(guest, secondTracking).position());
        action(receptionist, "/ops/queue", "/ops/queue/next", Map.of(), 302);
        action(receptionist, "/ops/queue", "/ops/queue/next", Map.of(), 409);
        assertEquals(QueueEntry.Status.CALLED, trackingValue(guest, tracking).status());
        var secondCall = trackingValue(guest, secondTracking);
        assertEquals(List.of(1L, 2L), secondCall.calledSerials());
        assertEquals(180L, java.time.Duration.between(secondCall.calledAt(), secondCall.callDeadline()).toSeconds());
        action(owner, "/ops/settings", "/ops/settings", Map.of("name", "Riverstone Bistro", "graceSeconds", "45"), 302);
        assertEquals(secondCall.callDeadline(), trackingValue(guest, secondTracking).callDeadline());
        var secondVersion = data.one(first.id(), where("serial").is(2), QueueEntry.class).orElseThrow();
        var recallPath = "/ops/queue/" + secondVersion.id() + "/action";
        var recall = Map.of("action", "RECALL", "version", secondVersion.version().toString());
        action(receptionist, "/ops/queue", recallPath, recall, 302);
        action(receptionist, "/ops/queue", recallPath, recall, 409);
        var recalled = trackingValue(guest, secondTracking);
        assertTrue(recalled.calledAt().isAfter(secondCall.calledAt()));
        assertEquals(45L, java.time.Duration.between(recalled.calledAt(), recalled.callDeadline()).toSeconds());
        var tv = page(guest, "/r/" + SLUG + "/tv").getResponse().getContentAsString();
        assertTrue(tv.contains("#1"));
        assertTrue(tv.contains("#2"));
        assertFalse(tv.contains("Private Visitor"));
        assertFalse(tv.contains("01700000001"));
        assertFalse(tv.contains(tracking));
        assertTrue(tv.contains("Enable Sound"));
        assertTrue(tv.contains("Test English"));

        var firstEntry = data.one(first.id(), where("serial").is(1), QueueEntry.class).orElseThrow();
        var actionPath = "/ops/queue/" + firstEntry.id() + "/action";
        action(other, "/ops/queue", actionPath, Map.of("action", "COMPLETE_AND_NEXT"), 404);
        action(receptionist, "/ops/queue", actionPath, Map.of("action", "COMPLETE_AND_NEXT"), 302);
        action(receptionist, "/ops/queue", actionPath, Map.of("action", "COMPLETE_AND_NEXT"), 409);
        assertEquals(QueueEntry.Status.COMPLETED, trackingValue(guest, tracking).status());
        assertEquals(QueueEntry.Status.CALLED, trackingValue(guest, secondTracking).status());
        assertTrue(page(owner, "/ops/history").getResponse().getContentAsString().contains("Completed"));

        action(receptionist, "/ops/queue", "/ops/queue/pause", Map.of("paused", "true"), 302);
        action(guest, JOIN, JOIN, contact, 409);
        var secondEntry = data.one(first.id(), where("serial").is(2), QueueEntry.class).orElseThrow();
        action(receptionist, "/ops/queue", "/ops/queue/" + secondEntry.id() + "/action", Map.of("action", "SKIP"), 302);
        action(receptionist, "/ops/queue", "/ops/queue/pause", Map.of("paused", "false"), 302);
        var manual = action(receptionist, "/ops/queue", "/ops/queue", contact, 302);
        var manualLink = (String) manual.getFlashMap().get("privateLink");
        assertNotNull(manualLink);
        action(guest, manualLink, manualLink, Map.of("action", "CANCELLED"), 302);
        assertEquals(QueueEntry.Status.CANCELLED, trackingValue(guest, manualLink).status());
        action(owner, "/ops/settings", "/ops/settings", Map.of("name", "Riverstone Queue", "contact", "123"), 302);
        action(receptionist, "/ops/settings", "/ops/settings", Map.of("name", "Unauthorized"), 403);
        assertEquals("Riverstone Queue", restaurants.findById(first.id()).orElseThrow().name());
        var voiceForm = Map.of("section", "voice", "enabled", "true", "language", "en", "count", "4",
                "interval", "15", "upcoming", "true", "upcomingCount", "3", "volume", "60", "speed", "85");
        action(receptionist, "/ops/settings", "/ops/settings", voiceForm, 403);
        action(owner, "/ops/settings", "/ops/settings", voiceForm, 302);
        var updatedVoice = new Restaurant.VoiceSettings(true, "en", 4, false, 15, true, 3, 60, 85, false);
        assertEquals(updatedVoice, restaurants.findById(first.id()).orElseThrow().settings().voice());
        assertEquals(Restaurant.VoiceSettings.defaults(), restaurants.findById(second.id()).orElseThrow().settings().voice());
        var tvDisplay = (com.dineflex.dineflex.service.Queues.Display) page(guest, "/r/" + SLUG + "/tv")
                .getModelAndView().getModel().get("display");
        assertEquals(updatedVoice, tvDisplay.voice());
        action(owner, "/ops/settings", "/ops/settings", Map.of("section", "voice", "reset", "true"), 302);
        assertEquals(Restaurant.VoiceSettings.defaults(), restaurants.findById(first.id()).orElseThrow().settings().voice());

        var legacySkipped = legacy(first.id(), 100, "+8801600000001", QueueEntry.Status.SKIPPED, Tokens.generate());
        String legacyToken = Tokens.generate();
        var legacyArrival = legacy(first.id(), 101, "+8801900000001", QueueEntry.Status.CHECKED_IN, legacyToken);
        assertEquals(QueueEntry.Status.WAITING, trackingValue(guest, "/r/" + SLUG + "/track/" + legacyToken).status());
        action(receptionist, "/ops/queue", "/ops/queue/next", Map.of(), 302);
        action(receptionist, "/ops/queue", "/ops/queue/" + legacyArrival.id() + "/action", Map.of("action", "COMPLETE"), 302);
        var legacyCompleted = data.get(first.id(), legacyArrival.id(), QueueEntry.class);
        assertEquals(QueueEntry.Status.COMPLETED, legacyCompleted.status());
        assertEquals(QueueEntry.Status.CHECKED_IN, legacyCompleted.history().get(0).status());
        action(guest, JOIN, JOIN, Map.of("name", "Returning visitor", "phone", "01600000001", "guests", "2"), 302);
        var released = data.get(first.id(), legacySkipped.id(), QueueEntry.class);
        assertFalse(released.active());
        assertEquals(legacySkipped.history(), released.history());

        var batchOne = legacy(first.id(), 102, "+8801900000002", QueueEntry.Status.WAITING, Tokens.generate());
        var batchTwo = legacy(first.id(), 103, "+8801900000003", QueueEntry.Status.WAITING, Tokens.generate());
        var picked = legacy(first.id(), 104, "+8801900000004", QueueEntry.Status.WAITING, Tokens.generate());
        String pickedPath = "/ops/queue/" + picked.id() + "/action";
        action(receptionist, "/ops/queue", pickedPath, Map.of("action", "CALL"), 302);
        action(receptionist, "/ops/queue", pickedPath, Map.of("action", "CALL"), 409);
        var batchSource = page(receptionist, "/ops/queue");
        assertTrue(batchSource.getResponse().getContentAsString().contains("Currently Called"));
        var csrf = (CsrfToken) batchSource.getRequest().getAttribute("_csrf");
        var otherCsrf = (CsrfToken) page(other, "/ops/queue").getRequest().getAttribute("_csrf");
        batch(other, otherCsrf, 404, batchOne.id());
        batch(receptionist, csrf, 400, batchOne.id(), batchOne.id());
        batch(receptionist, csrf, 409, batchOne.id(), picked.id());
        assertEquals(QueueEntry.Status.WAITING, data.get(first.id(), batchOne.id(), QueueEntry.class).status());
        batch(receptionist, csrf, 302, batchTwo.id(), batchOne.id());
        assertEquals(QueueEntry.Status.CALLED, data.get(first.id(), batchOne.id(), QueueEntry.class).status());
        assertEquals(QueueEntry.Status.CALLED, data.get(first.id(), batchTwo.id(), QueueEntry.class).status());
        assertEquals(QueueEntry.Status.WAITING, data.one(first.id(), where("serial").is(4), QueueEntry.class).orElseThrow().status());
        verifyConcurrentCall(first.id(), receptionist, csrf);
        for (int index = 1; index <= 12; index++) {
            legacy(second.id(), index, "+88018000000" + String.format(java.util.Locale.ROOT, "%02d", index),
                    QueueEntry.Status.CALLED, Tokens.generate());
        }
        var otherDisplay = (com.dineflex.dineflex.service.Queues.Display) page(guest, "/r/other-queue/tv")
                .getModelAndView().getModel().get("display");
        assertEquals(12, otherDisplay.called().size());
        assertEquals(12L, otherDisplay.called().get(11));
        assertFalse(mongo.collectionExists("restaurant_tables"));
        assertFalse(mongo.collectionExists("dining_sessions"));
        assertFalse(mongo.collectionExists("payments"));
    }

    private void batch(MockHttpSession browser, CsrfToken csrf, int expected, String... ids) throws Exception {
        String path = "/ops/queue/call-selected";
        mvc.perform(post(path).servletPath(path).session(browser).param(csrf.getParameterName(), csrf.getToken()).param("ids", ids))
                .andExpect(status().is(expected));
    }

    private void verifyConcurrentCall(String tenant, MockHttpSession browser, CsrfToken csrf) throws Exception {
        var entry = legacy(tenant, 105, "+8801900000005", QueueEntry.Status.WAITING, Tokens.generate());
        String path = "/ops/queue/" + entry.id() + "/action";
        var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Integer> request = () -> {
            start.await();
            return mvc.perform(post(path).servletPath(path).session(browser).param(csrf.getParameterName(), csrf.getToken())
                    .param("action", "CALL")).andReturn().getResponse().getStatus();
        };
        try {
            var first = workers.submit(request);
            var second = workers.submit(request);
            start.countDown();
            var statuses = new java.util.ArrayList<>(List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS)));
            statuses.sort(Integer::compareTo);
            assertEquals(List.of(302, 409), statuses);
            var stored = data.get(tenant, entry.id(), QueueEntry.class);
            assertEquals(1, stored.history().stream().filter(change -> change.status() == QueueEntry.Status.CALLED).count());
        } finally {
            workers.shutdownNow();
        }
    }

    private QueueEntry legacy(String tenant, long serial, String phone, QueueEntry.Status state, String token) {
        var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        return data.insert(new QueueEntry(null, tenant, serial, "Test fixture", phone, 1, Tokens.digest(token),
                true, state, now, now, now, List.of(new QueueEntry.Action(state, now, "fixture", "")), null));
    }

    private com.dineflex.dineflex.service.Queues.QueueTracking trackingValue(MockHttpSession browser, String path) throws Exception {
        return (com.dineflex.dineflex.service.Queues.QueueTracking) page(browser, path).getModelAndView().getModel().get("entry");
    }

    private MockHttpSession login(String email) throws Exception {
        var browser = new MockHttpSession();
        var result = action(browser, "/login", "/login", Map.of("username", email, "password", PASSWORD), 302);
        assertEquals("/ops/queue", result.getResponse().getRedirectedUrl());
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MvcResult page(MockHttpSession browser, String path) throws Exception {
        return mvc.perform(get(path).servletPath(path).session(browser)).andExpect(status().isOk()).andReturn();
    }

    private MvcResult action(MockHttpSession browser, String source, String target, Map<String, String> values, int expected) throws Exception {
        var csrf = (CsrfToken) page(browser, source).getRequest().getAttribute("_csrf");
        var form = post(target).servletPath(target).session(browser).param(csrf.getParameterName(), csrf.getToken());
        values.forEach(form::param);
        return mvc.perform(form).andExpect(status().is(expected)).andReturn();
    }
}
