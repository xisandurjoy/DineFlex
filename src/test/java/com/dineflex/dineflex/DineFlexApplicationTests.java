package com.dineflex.dineflex;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.model.Staff;
import com.dineflex.dineflex.repository.TenantData;
import com.dineflex.dineflex.security.CurrentStaff;
import com.dineflex.dineflex.security.StaffPrincipal;
import com.dineflex.dineflex.service.Branding;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.bson.Document;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static com.dineflex.dineflex.model.QueueEntry.Status.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.initialize=false", "app.local-demo-access=true", "server.address=127.0.0.1",
        "app.base-url=https://durbin.example.test",
        "spring.mongodb.uri=mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=1000",
        "logging.level.org.mongodb.driver.cluster=OFF"
})
@AutoConfigureMockMvc
@ActiveProfiles("production")
class DineFlexApplicationTests {

    @Autowired MockMvc mvc;
    @Autowired MongoConverter converter;
    @MockitoBean Tenants tenants;
    @MockitoBean Queues queues;
    @MockitoBean Branding branding;
    @MockitoBean CurrentStaff staffService;
    @MockitoBean TenantData data;

    @Test
    void contextLoads() {
    }

    @Test
    void printablePosterDownloadsThePermanentPublicQr() throws Exception {
        var restaurant = new Restaurant("tenant", "durbin", "Durbin Bangla", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        var principal = new StaffPrincipal(new Staff("staff", restaurant.id(), "staff@example.test", "Staff",
                "unused", Role.RECEPTIONIST, true, Set.of(), 0L));
        var session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
        mvc.perform(get("/ops/qr").servletPath("/ops/qr").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Durbin Bangla")))
                .andExpect(content().string(containsString(">Print poster</button>")))
                .andExpect(content().string(containsString("https://durbin.example.test/r/durbin/queue")));

        String download = "/ops/qr/queue.png";
        var response = mvc.perform(get(download).servletPath(download).session(session).param("download", "true"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"))
                .andExpect(header().string("Content-Disposition", containsString("attachment"))).andReturn().getResponse();
        try (var png = new ByteArrayInputStream(response.getContentAsByteArray())) {
            var image = ImageIO.read(png);
            assertEquals(1600, image.getWidth());
            assertEquals(1600, image.getHeight());
            var pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
            var source = new RGBLuminanceSource(image.getWidth(), image.getHeight(), pixels);
            var decoded = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source)));
            assertEquals("https://durbin.example.test/r/durbin/queue", decoded.getText());
        }
    }

    @Test
    void staffReportsRenderInBothLanguagesAndExportOnlyAggregates() throws Exception {
        String path = "/ops/reports";
        String export = path + "/export.csv";
        mvc.perform(get(export).servletPath(export)).andExpect(redirectedUrl("/login"));
        var restaurant = new Restaurant("tenant", "test-restaurant", "Durbin Bangla", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        var principal = new StaffPrincipal(new Staff("staff", restaurant.id(), "staff@example.test", "Staff",
                "unused", Role.RECEPTIONIST, true, Set.of(), 0L));
        var session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
        var created = Instant.parse("2026-01-01T13:00:00Z");
        var history = List.of(new Document("status", "WAITING").append("at", java.util.Date.from(created))
                        .append("actor", "staff-private-id"),
                new Document("status", "CALLED").append("at", java.util.Date.from(created.plusSeconds(900)))
                        .append("actor", "staff-private-id"));
        var sample = converter.read(TenantData.QueueReportEntry.class,
                new Document("guests", 4).append("active", false).append("status", "COMPLETED")
                        .append("createdAt", java.util.Date.from(created)).append("businessDay", "2026-01-01")
                        .append("history", history));
        when(data.queueReportEntries(eq("tenant"), eq("2026-01-01"), eq("2026-01-01"), any(), any()))
                .thenAnswer(call -> Stream.of(sample));

        mvc.perform(get(path).servletPath(path).session(session).param("period", "CUSTOM")
                        .param("start", "2026-01-01").param("end", "2026-01-01"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Hourly arrivals")))
                .andExpect(content().string(containsString("Peak arrival hours: 19:00")))
                .andExpect(content().string(containsString("15.0 min")))
                .andExpect(content().string(containsString("data-print")))
                .andExpect(content().string(not(containsString("staff-private-id"))));
        mvc.perform(get(path).servletPath(path).session(session).param("period", "CUSTOM")
                        .param("start", "2026-01-01").param("end", "2026-01-01").param("lang", "bn"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("দৈনিক অতিথির সংখ্যা")));
        mvc.perform(get(export).servletPath(export).session(session).param("period", "CUSTOM")
                        .param("start", "2026-01-01").param("end", "2026-01-01"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("queue-report-2026-01-01")))
                .andExpect(content().string(containsString("summary,registered_guests,,,,4")))
                .andExpect(content().string(containsString("hour,19:00,1,4,15.0,")))
                .andExpect(content().string(not(containsString("staff-private-id"))))
                .andExpect(content().string(not(containsString("trackingHash"))));
        mvc.perform(get(path).servletPath(path).session(session).param("period", "CUSTOM")
                        .param("start", "2026-02-01").param("end", "2026-01-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void tvBackUsesAuthenticatedQueueAccessAndDisplayLanguagePersists() throws Exception {
        String tv = "/r/test-restaurant/tv";
        String registration = "/r/test-restaurant/queue";
        var restaurant = new Restaurant("tenant", "test-restaurant", "Test Restaurant", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        when(tenants.publicRestaurant(restaurant.slug())).thenReturn(restaurant);
        when(queues.display(restaurant.slug())).thenReturn(new Queues.Display(restaurant.name(), false,
                List.of(15L, 16L), List.of(17L), List.of(new Queues.DisplayCall("15", 1, 0, "2026-01-01"),
                new Queues.DisplayCall("16", 2, 0, "2026-01-02")), List.of("17"), restaurant.settings().voice(), 0,
                Queues.RegistrationStatus.OPEN, "2026-01-02", List.of(new Queues.DisplayNumber("17", "2026-01-02"))));

        var guest = new MockHttpSession();
        mvc.perform(get(tv).session(guest).param("lang", "bn")).andExpect(status().isOk())
                .andExpect(content().string(containsString("lang=\"bn\"")))
                .andExpect(content().string(containsString("ফিরে যান")))
                .andExpect(content().string(containsString("এখন ডাকা হচ্ছে")))
                .andExpect(content().string(containsString(">বাংলা ভয়েস পরীক্ষা</button>")))
                .andExpect(content().string(containsString(">ইংরেজি ভয়েস পরীক্ষা</button>")))
                .andExpect(content().string(not(containsString("??"))))
                .andExpect(content().string(containsString("href=\"" + registration + "\"")));
        mvc.perform(get(tv).session(guest)).andExpect(status().isOk())
                .andExpect(content().string(containsString(">বাংলা ভয়েস পরীক্ষা</button>")));
        mvc.perform(get(tv).session(guest).param("lang", "en")).andExpect(status().isOk())
                .andExpect(content().string(containsString(">Back</span>")))
                .andExpect(content().string(containsString(">Test Bangla</button>")))
                .andExpect(content().string(not(containsString("??"))))
                .andExpect(content().string(containsString("#16")));
        mvc.perform(get(tv).session(guest)).andExpect(status().isOk())
                .andExpect(content().string(containsString(">Test English</button>")));
        mvc.perform(get("/ops/queue").servletPath("/ops/queue").session(guest))
                .andExpect(redirectedUrl("/login"));
        mvc.perform(get("/api/public/test-restaurant/display").servletPath("/api/public/test-restaurant/display"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.calls[1].serial").value("16"))
                .andExpect(jsonPath("$.calls[1].sequence").value(2)).andExpect(jsonPath("$.voice.count").value(3))
                .andExpect(jsonPath("$.name").doesNotExist()).andExpect(jsonPath("$.phone").doesNotExist());

        var principal = new StaffPrincipal(new Staff("staff", restaurant.id(), "staff@example.test", "Staff",
                "unused", Role.RECEPTIONIST, true, Set.of(), 0L));
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        var staffSession = new MockHttpSession();
        staffSession.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(auth));
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        mvc.perform(get(tv).session(staffSession)).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/ops/queue\"")));
        when(tenants.queueStaff(Queues.OPERATORS)).thenThrow(Problem.denied());
        mvc.perform(get(tv).session(staffSession)).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + registration + "\"")));
    }

    @Test
    void staffCanOpenAndSubmitTheWalkInFormAndSeeWhyRegistrationIsUnavailable() throws Exception {
        String path = "/ops/queue";
        var policy = new com.dineflex.dineflex.model.QueuePolicy("00:00", "", "", 2);
        var settings = new Restaurant.Settings("", "", "Asia/Dhaka", false, 180,
                Restaurant.VoiceSettings.defaults(), null, policy, false);
        var restaurant = new Restaurant("tenant", "test-restaurant", "Test Restaurant", true, settings, 0L);
        var principal = new StaffPrincipal(new Staff("staff", restaurant.id(), "staff@example.test", "Staff",
                "unused", Role.RECEPTIONIST, true, Set.of(), 0L));
        var session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        when(queues.workspace(false)).thenReturn(new Queues.Workspace(restaurant, List.of(), List.of(), List.of(), 0));
        when(queues.walkIn("Walk-in visitor", "01700000001", 3)).thenReturn(new Queues.Registration(1, "private-key"));

        var page = mvc.perform(get(path).servletPath(path).session(session))
                .andExpect(status().isOk()).andExpect(content().string(containsString("+ Add Customer")))
                .andExpect(content().string(containsString("name=\"phone\"")))
                .andExpect(content().string(containsString("name=\"guests\""))).andReturn();
        var csrf = (CsrfToken) page.getRequest().getAttribute("_csrf");
        mvc.perform(post(path).servletPath(path).session(session)
                        .param(csrf.getParameterName(), csrf.getToken())
                        .param("name", "Walk-in visitor").param("phone", "01700000001").param("guests", "3"))
                .andExpect(redirectedUrl(path))
                .andExpect(flash().attribute("privateLink", "/r/test-restaurant/track/private-key"));
        verify(queues).walkIn("Walk-in visitor", "01700000001", 3);

        when(queues.workspace(false)).thenReturn(new Queues.Workspace(restaurant, List.of(), List.of(), List.of(), 2));
        mvc.perform(get(path).servletPath(path).session(session))
                .andExpect(status().isOk()).andExpect(content().string(containsString("+ Add Customer")))
                .andExpect(content().string(containsString("The waiting queue is full.")))
                .andExpect(content().string(not(containsString("name=\"phone\""))));
        mvc.perform(get(path).servletPath(path).session(session).param("lang", "bn"))
                .andExpect(content().string(containsString("+ গ্রাহক যোগ করুন")));
    }

    @Test
    void queueAndTrackingRenderTimersAndHistoryRestoreUsesStaffCsrf() throws Exception {
        var restaurant = new Restaurant("tenant", "test-restaurant", "Test Restaurant", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        var principal = new StaffPrincipal(new Staff("staff", restaurant.id(), "staff@example.test", "Staff",
                "unused", Role.RECEPTIONIST, true, Set.of(), 0L));
        var session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())));
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        var time = Instant.parse("2026-01-01T12:00:00Z");
        var waiting = new QueueEntry("waiting", restaurant.id(), 15, "Waiting Guest", "+8801700000001",
                3, "hash", true, WAITING, time, null, null, List.of(), 1L);
        var called = new QueueEntry("called", restaurant.id(), 16, "Called Guest", "+8801700000002",
                7, "hash", true, CALLED, time, time, null, List.of(), 1L);
        var skipped = new QueueEntry("skipped", restaurant.id(), 17, "Skipped Guest", "+8801700000003",
                2, "hash", false, SKIPPED, time, null, null, List.of(), 2L);
        when(queues.workspace(false, Queues.GroupSize.THREE_FOUR))
                .thenReturn(new Queues.Workspace(restaurant, List.of(waiting), List.of(called), List.of(), 2));
        when(queues.workspace(true)).thenReturn(new Queues.Workspace(restaurant, List.of(), List.of(), List.of(skipped), 0));

        mvc.perform(get("/ops/queue").servletPath("/ops/queue").session(session).param("groupSize", "THREE_FOUR"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("name=\"groupSize\"")))
                .andExpect(content().string(containsString("Voice announcements")))
                .andExpect(content().string(containsString("aria-pressed=\"true\"")))
                .andExpect(content().string(containsString("data-waiting-since")))
                .andExpect(content().string(containsString("data-overdue")));
        var history = mvc.perform(get("/ops/history").servletPath("/ops/history").session(session))
                .andExpect(status().isOk()).andExpect(content().string(containsString("value=\"RESTORE\""))).andReturn();
        var csrf = (CsrfToken) history.getRequest().getAttribute("_csrf");
        mvc.perform(post("/ops/queue/voice").servletPath("/ops/queue/voice").session(session)
                        .param(csrf.getParameterName(), csrf.getToken()).param("enabled", "false"))
                .andExpect(redirectedUrl("/ops/queue"));
        verify(queues).voiceEnabled(false);
        String restore = "/ops/queue/skipped/action";
        mvc.perform(post(restore).servletPath(restore).session(session)
                        .param(csrf.getParameterName(), csrf.getToken()).param("action", "RESTORE").param("version", "2"))
                .andExpect(redirectedUrl("/ops/queue"));
        verify(queues).restore("skipped", 2L);

    }

    @Test
    void privateTrackingShowsLiveStagesAndCancelsOnlyThroughThePrivateLink() throws Exception {
        String slug = "test-restaurant";
        String token = "private";
        String path = "/r/" + slug + "/track/" + token;
        var time = Instant.parse("2026-01-01T12:00:00Z");
        var guest = new MockHttpSession();
        when(queues.queueTracking(slug, token)).thenReturn(new Queues.QueueTracking(15, WAITING, 3, 5L,
                16L, List.of(16L, 17L), null, null, time, 5L, "2026-01-01"));
        var tracking = mvc.perform(get(path).servletPath(path).session(guest)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Your serial number")))
                .andExpect(content().string(containsString("#15")))
                .andExpect(content().string(containsString("#16")))
                .andExpect(content().string(containsString("#17")))
                .andExpect(content().string(containsString("Waiting groups ahead</dt><dd>4</dd>")))
                .andExpect(content().string(containsString("Estimated remaining wait")))
                .andExpect(content().string(containsString("About 5 min")))
                .andExpect(content().string(containsString("Cancel your serial and leave the queue?")))
                .andExpect(content().string(containsString("data-tracking-connection"))).andReturn();

        when(queues.queueTracking(slug, token)).thenReturn(new Queues.QueueTracking(15, WAITING, 3, 3L,
                16L, List.of(16L, 17L), null, null, time, 5L, "2026-01-01"));
        mvc.perform(get(path).servletPath(path).session(guest))
                .andExpect(content().string(containsString(">Get Ready</span>")));
        mvc.perform(get(path).servletPath(path).session(guest).param("lang", "bn"))
                .andExpect(content().string(containsString(">প্রস্তুত থাকুন</span>")));
        when(queues.queueTracking(slug, token)).thenReturn(new Queues.QueueTracking(15, CALLED, 3, null,
                15L, List.of(15L, 16L), time, time.plusSeconds(180), null, null, "2026-01-01"));
        mvc.perform(get(path).servletPath(path).session(guest).param("lang", "en"))
                .andExpect(content().string(containsString(">Your Turn</span>")))
                .andExpect(content().string(containsString("data-tracking-call=\"2026-01-01T12:00:00Z\"")));
        mvc.perform(post(path).servletPath(path).session(guest).param("action", "CANCELLED"))
                .andExpect(status().isForbidden());
        var csrf = (CsrfToken) tracking.getRequest().getAttribute("_csrf");
        mvc.perform(post(path).servletPath(path).session(guest).param("action", "CANCELLED")
                        .param(csrf.getParameterName(), csrf.getToken()))
                .andExpect(redirectedUrl(path));
        verify(queues).customerAction(slug, token, CANCELLED);
        when(queues.queueTracking(slug, token)).thenReturn(new Queues.QueueTracking(15, CANCELLED, 3, null,
                null, List.of(), null, null, null, null, "2026-01-01"));
        mvc.perform(get(path).servletPath(path).session(guest))
                .andExpect(content().string(containsString(">Cancelled</span>")))
                .andExpect(content().string(not(containsString("Cancel my serial"))));
    }

    @Test
    void voiceSettingsRenderBindAndRoundTripWithLegacyDefaults() throws Exception {
        var oldSettings = new Document("description", "").append("contact", "").append("zone", "Asia/Dhaka")
                .append("queuePaused", false).append("graceSeconds", 45);
        var oldRestaurant = new Document("_id", "tenant").append("slug", "test-restaurant").append("name", "Test")
                .append("active", true).append("version", 0L).append("settings", oldSettings);
        var restaurant = converter.read(Restaurant.class, oldRestaurant);
        assertEquals(Restaurant.VoiceSettings.defaults(), restaurant.settings().voice());

        var owner = new Staff("owner", restaurant.id(), "owner@example.test", "Owner", "unused",
                Role.OWNER, true, Set.of(), 0L);
        var principal = new StaffPrincipal(owner);
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        var session = new MockHttpSession();
        session.setAttribute(SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(auth));
        when(tenants.queueStaff(Queues.OPERATORS)).thenReturn(restaurant);
        when(staffService.require(Queues.OPERATORS)).thenReturn(owner);
        var page = mvc.perform(get("/ops/settings").servletPath("/ops/settings").session(session))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Voice Announcement Settings")))
                .andExpect(content().string(containsString("Business-day reset time")))
                .andExpect(content().string(containsString("Reset to Defaults"))).andReturn();
        var csrf = (CsrfToken) page.getRequest().getAttribute("_csrf");
        mvc.perform(post("/ops/settings").servletPath("/ops/settings").session(session)
                        .param(csrf.getParameterName(), csrf.getToken()).param("section", "daily")
                        .param("resetTime", "04:00").param("opensAt", "16:00").param("closesAt", "02:00").param("capacity", "25"))
                .andExpect(redirectedUrl("/ops/settings?saved"));
        verify(queues).queuePolicy(new com.dineflex.dineflex.model.QueuePolicy("04:00", "16:00", "02:00", 25));
        mvc.perform(post("/ops/settings").servletPath("/ops/settings").session(session)
                        .param(csrf.getParameterName(), csrf.getToken()).param("section", "voice")
                        .param("enabled", "true").param("language", "en").param("count", "4")
                        .param("untilResolved", "true").param("interval", "15").param("upcomingCount", "5")
                        .param("volume", "60").param("speed", "85"))
                .andExpect(redirectedUrl("/ops/settings?saved"));
        var voice = new Restaurant.VoiceSettings(true, "en", 4, true, 15, false, 5, 60, 85, false);
        verify(queues).voiceSettings(voice);
        var stored = new Document();
        converter.write(voice, stored);
        assertEquals(voice, converter.read(Restaurant.VoiceSettings.class, stored));

        mvc.perform(post("/ops/settings").servletPath("/ops/settings").session(session)
                        .param(csrf.getParameterName(), csrf.getToken()).param("section", "voice").param("reset", "true"))
                .andExpect(redirectedUrl("/ops/settings?saved"));
        verify(queues).voiceSettings(Restaurant.VoiceSettings.defaults());
    }
}
