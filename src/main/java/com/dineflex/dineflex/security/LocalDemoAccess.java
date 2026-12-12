package com.dineflex.dineflex.security;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.model.Staff;
import com.dineflex.dineflex.repository.RestaurantRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;

public final class LocalDemoAccess extends OncePerRequestFilter {
    public static final String ONLINE_DATABASE = "dineflex_online_demo";
    private final RestaurantRepository restaurants;
    private final boolean online;

    public LocalDemoAccess(RestaurantRepository restaurants, boolean online) {
        this.restaurants = restaurants;
        this.online = online;
    }

    public static boolean onlineEnabled(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("online-demo & !prod & !production"));
    }

    public static boolean enabled(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("(demo | dev) & !prod & !production & !online-demo"))
                && environment.getProperty("app.local-demo-access", Boolean.class, false)
                && "127.0.0.1".equals(environment.getProperty("server.address"))
                && "none".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", "none"));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = request.getServletPath();
        if (online) return path.startsWith("/assets/") || path.equals("/health");
        String host = request.getServerName().toLowerCase(Locale.ROOT);
        return path.startsWith("/assets/") || !"127.0.0.1".equals(request.getLocalAddr())
                || !"127.0.0.1".equals(request.getRemoteAddr())
                || "cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                || !("localhost".equals(host) || "127.0.0.1".equals(host))
                || Collections.list(request.getHeaderNames()).stream().map(name -> name.toLowerCase(Locale.ROOT))
                    .anyMatch(name -> name.equals("forwarded") || name.startsWith("x-forwarded-"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        request.setAttribute("localDemoAccess", true);
        request.setAttribute("onlineDemo", online);
        var path = request.getServletPath();
        boolean staffRoute = path.equals("/ops") || path.startsWith("/ops/") || path.equals("/login")
                || path.equals("/r/" + Restaurant.DEMO_SLUG + "/tv")
                || (path.equals("/live") && "staff".equals(request.getParameter("view")));
        if (staffRoute && SecurityContextHolder.getContext().getAuthentication() == null) {
            restaurants.findBySlug(Restaurant.DEMO_SLUG).filter(Restaurant::active).ifPresent(restaurant -> {
                        String id = online ? "online-demo" : "local-demo";
                        var account = new Staff(id, restaurant.id(), id, "Demo manager",
                                "", Role.MANAGER, true, Set.of(), 0L);
                        var context = SecurityContextHolder.createEmptyContext();
                        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                                new Operator(account), null, AuthorityUtils.createAuthorityList("ROLE_MANAGER")));
                        SecurityContextHolder.setContext(context);
                    });
        }
        if (path.equals("/login") && "GET".equals(request.getMethod())
                && (online || SecurityContextHolder.getContext().getAuthentication() != null)) {
            response.sendRedirect(request.getContextPath() + "/ops/queue");
            return;
        }
        chain.doFilter(request, response);
    }

    record Operator(Staff account) implements java.security.Principal {
        @Override public String getName() { return account.id(); }
    }
}
