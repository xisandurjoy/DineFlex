package com.dineflex.dineflex.config;

import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.service.Branding;
import com.dineflex.dineflex.service.QueueReports;
import com.dineflex.dineflex.service.Queues;
import com.mongodb.client.MongoDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.initialize=false", "app.base-url=https://demo.example.test",
        "spring.mongodb.uri=mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=1000",
        "logging.level.org.mongodb.driver.cluster=OFF"
})
@AutoConfigureMockMvc
@ActiveProfiles("online-demo")
class OnlineDemoAccessTests {
    @Autowired MockMvc mvc;
    @MockitoBean RestaurantRepository restaurants;
    @MockitoBean Queues queues;
    @MockitoBean Branding branding;
    @MockitoBean QueueReports reports;

    @Test
    void publicDemoPagesWorkWithoutLoginAndHideLegacyGuestDetails() throws Exception {
        var restaurant = new Restaurant("demo", Restaurant.DEMO_SLUG, "Durbin Bangla", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        when(restaurants.findBySlug(restaurant.slug())).thenReturn(Optional.of(restaurant));
        when(restaurants.findById(restaurant.id())).thenReturn(Optional.of(restaurant));
        var date = LocalDate.of(2026, 1, 1);
        var entry = new QueueEntry("entry", "demo", 1, "Legacy name", "+8801700000001", 2, "hash", true,
                QueueEntry.Status.WAITING, Instant.now(), null, null, List.of(), 0L);
        when(queues.workspace(false)).thenReturn(new Queues.Workspace(restaurant, List.of(entry), List.of(), List.of(), 1));
        when(queues.registrationStatus(org.mockito.ArgumentMatchers.eq(restaurant), org.mockito.ArgumentMatchers.any()))
                .thenReturn(Queues.RegistrationStatus.OPEN);
        when(reports.generate(QueueReports.Period.TODAY, null, null)).thenReturn(new QueueReports.Result(restaurant,
                new QueueReports.DateRange(date, date), QueueReports.summarize(Stream.empty(), restaurant.settings().queuePolicy())));
        when(queues.display(restaurant.slug())).thenReturn(new Queues.Display(restaurant.displayName(), false, List.of(),
                List.of(), List.of(), List.of(), restaurant.settings().voice(), 0, Queues.RegistrationStatus.OPEN,
                date.toString(), List.of()));

        mvc.perform(get("/ops/queue").servletPath("/ops/queue").with(request -> {
            request.setRemoteAddr("192.0.2.10");
            return request;
        })).andExpect(status().isOk()).andExpect(content().string(containsString("Demo group 1")))
                .andExpect(content().string(not(containsString("Legacy name"))))
                .andExpect(content().string(not(containsString("+8801700000001"))))
                .andExpect(content().string(not(containsString("/logout"))));
        for (String path : List.of("/ops/settings", "/ops/reports", "/ops/qr", "/r/" + Restaurant.DEMO_SLUG + "/tv")) {
            mvc.perform(get(path).servletPath(path)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("href=\"/login\""))))
                    .andExpect(content().string(not(containsString("/logout"))));
        }
        String join = "/r/" + Restaurant.DEMO_SLUG + "/queue";
        mvc.perform(get(join).servletPath(join)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Demo contact code")))
                .andExpect(content().string(not(containsString("autocomplete=\"tel\""))));
        mvc.perform(get("/login").servletPath("/login")).andExpect(redirectedUrl("/ops/queue"));
        mvc.perform(post("/ops/queue/next").servletPath("/ops/queue/next")).andExpect(status().isForbidden());
    }

    @Test
    void onlineDemoRejectsOtherDatabasesAndMixedProductionProfiles() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("online-demo");
        var factory = mock(MongoDatabaseFactory.class);
        var database = mock(MongoDatabase.class);
        when(factory.getMongoDatabase()).thenReturn(database);
        when(database.getName()).thenReturn("dineflex");
        var config = new MongoConfig();
        assertThrows(IllegalStateException.class, () -> config.mongoTransactionManager(factory, environment));
        when(database.getName()).thenReturn("dineflex_online_demo");
        environment.setActiveProfiles("online-demo", "production");
        assertThrows(IllegalStateException.class, () -> config.mongoTransactionManager(factory, environment));
    }
}
