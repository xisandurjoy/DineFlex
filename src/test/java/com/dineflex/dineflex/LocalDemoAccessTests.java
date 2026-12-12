package com.dineflex.dineflex;

import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.repository.StaffRepository;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.QueueReports;
import com.dineflex.dineflex.service.Branding;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.time.LocalDate;
import java.util.stream.Stream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.web.context.HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.initialize=false", "app.demo.seed=false",
        "spring.mongodb.uri=mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=1000",
        "logging.level.org.mongodb.driver.cluster=OFF"
})
@AutoConfigureMockMvc
class LocalDemoAccessTests {
    @Autowired MockMvc mvc;
    @MockitoBean StaffRepository staff;
    @MockitoBean RestaurantRepository restaurants;
    @MockitoBean Queues queues;
    @MockitoBean QueueReports reports;
    @MockitoBean Branding branding;

    @Test
    void defaultDemoOpensStaffPagesWithoutAnAccountAndKeepsLoopbackAndCsrfRestrictions() throws Exception {
        var restaurant = new Restaurant("demo", Restaurant.DEMO_SLUG, "Riverstone Bistro", true,
                Restaurant.Settings.defaults("Asia/Dhaka"), 0L);
        when(restaurants.findBySlug(restaurant.slug())).thenReturn(Optional.of(restaurant));
        when(restaurants.findById(restaurant.id())).thenReturn(Optional.of(restaurant));
        when(queues.workspace(false)).thenReturn(new Queues.Workspace(restaurant, List.of(), List.of(), List.of(), 0));
        var date = LocalDate.of(2026, 1, 1);
        when(reports.generate(QueueReports.Period.TODAY, null, null)).thenReturn(new QueueReports.Result(restaurant,
                new QueueReports.DateRange(date, date), QueueReports.summarize(Stream.empty(), restaurant.settings().queuePolicy())));
        when(queues.display(restaurant.slug())).thenReturn(new Queues.Display(restaurant.displayName(), false, List.of(),
                List.of(), List.of(), List.of(), restaurant.settings().voice(), 0, Queues.RegistrationStatus.OPEN,
                date.toString(), List.of()));

        var page = mvc.perform(get("/ops/queue").servletPath("/ops/queue"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Durbin Bangla")))
                .andExpect(content().string(containsString("Powered by DineFlex")))
                .andExpect(content().string(not(containsString("/logout"))))
                .andReturn();
        assertNull(page.getRequest().getSession().getAttribute(SPRING_SECURITY_CONTEXT_KEY));
        mvc.perform(get("/ops/settings").servletPath("/ops/settings"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Reset to Defaults")));
        mvc.perform(get("/ops/reports").servletPath("/ops/reports")).andExpect(status().isOk());
        mvc.perform(get("/ops/tv").servletPath("/ops/tv"))
                .andExpect(redirectedUrl("/r/" + Restaurant.DEMO_SLUG + "/tv"));
        String tv = "/r/" + Restaurant.DEMO_SLUG + "/tv";
        mvc.perform(get(tv).servletPath(tv)).andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/ops/queue\"")))
                .andExpect(content().string(not(containsString("href=\"/login\""))));
        mvc.perform(get("/")).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/login\""))));
        mvc.perform(get("/login").servletPath("/login")).andExpect(redirectedUrl("/ops/queue"));
        mvc.perform(get("/ops").servletPath("/ops")).andExpect(redirectedUrl("/ops/queue"));
        mvc.perform(get("/ops/queue").servletPath("/ops/queue").with(request -> {
            request.setRemoteAddr("192.0.2.10");
            return request;
        })).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/ops/queue").servletPath("/ops/queue").header("X-Forwarded-For", "127.0.0.1"))
                .andExpect(redirectedUrl("/login"));
        mvc.perform(get("/ops/queue").servletPath("/ops/queue").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(redirectedUrl("/login"));
        mvc.perform(post("/ops/queue/next").servletPath("/ops/queue/next")).andExpect(status().isForbidden());
        when(restaurants.findBySlug(restaurant.slug())).thenReturn(Optional.empty());
        mvc.perform(get("/ops/queue").servletPath("/ops/queue")).andExpect(redirectedUrl("/login"));
        verifyNoInteractions(staff);
    }
}
