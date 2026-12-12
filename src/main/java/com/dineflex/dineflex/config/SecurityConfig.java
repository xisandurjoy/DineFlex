package com.dineflex.dineflex.config;

import com.dineflex.dineflex.repository.StaffRepository;
import com.dineflex.dineflex.repository.RestaurantRepository;
import com.dineflex.dineflex.security.LocalDemoAccess;
import com.dineflex.dineflex.security.StaffPrincipal;
import com.dineflex.dineflex.utility.QrCodes;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import java.util.Locale;

@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwords() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    UserDetailsService staffLogin(StaffRepository staff) {
        return email -> staff.findByEmailAndRoleIn(email.strip().toLowerCase(Locale.ROOT),
                        java.util.List.of(com.dineflex.dineflex.enums.Role.values()))
                .map(StaffPrincipal::new).orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Environment environment, RestaurantRepository restaurants, QrCodes qr) throws Exception {
        boolean onlineDemo = LocalDemoAccess.onlineEnabled(environment);
        if (onlineDemo || LocalDemoAccess.enabled(environment)) {
            http.addFilterBefore(new LocalDemoAccess(restaurants, onlineDemo), AnonymousAuthenticationFilter.class);
        }
        if (!onlineDemo) http.formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/ops/queue", true))
                .logout(logout -> logout.logoutSuccessUrl("/"));
        else http.logout(logout -> logout.disable());
        return http.authorizeHttpRequests(routes -> routes
                        .requestMatchers("/", "/login", "/error", "/health", "/assets/**", "/live", "/r/{slug}/queue",
                                "/r/{slug}/track/{token}", "/r/{slug}/tv", "/r/{slug}/logo",
                                "/api/public/{slug}/queue/{token}", "/api/public/{slug}/display").permitAll()
                        .requestMatchers("/ops", "/ops/queue", "/ops/history", "/ops/reports", "/ops/reports/export.csv", "/ops/settings", "/ops/tv",
                                "/ops/qr", "/ops/qr/queue.png", "/ops/queue/next", "/ops/queue/pause",
                                "/ops/queue/call-selected", "/ops/queue/announce", "/ops/queue/voice", "/ops/queue/override",
                                "/ops/queue/{id}/action").hasAnyRole("OWNER", "MANAGER", "RECEPTIONIST")
                        .anyRequest().denyAll())
                .headers(headers -> headers.referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .contentSecurityPolicy(policy -> policy.policyDirectives(
                                "default-src 'self'; script-src 'self' https://cdn.jsdelivr.net; "
                                + "style-src 'self' https://cdn.jsdelivr.net https://fonts.googleapis.com; "
                                + "font-src 'self' https://fonts.gstatic.com; img-src 'self' data:; "
                                + "connect-src 'self' " + qr.webSocketOrigin() + "; object-src 'none'; "
                                + "base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }
}
