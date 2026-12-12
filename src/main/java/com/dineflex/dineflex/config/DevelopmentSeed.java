package com.dineflex.dineflex.config;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.model.*;
import com.dineflex.dineflex.repository.*;
import com.dineflex.dineflex.security.LocalDemoAccess;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Set;

@Component
@Profile("(dev | demo | online-demo) & !prod & !production")
@Order(20)
public class DevelopmentSeed implements ApplicationRunner {
    private static final String DEMO_SLUG = Restaurant.DEMO_SLUG;
    private static final Set<Role> DEMO_ROLES = Set.of(Role.MANAGER, Role.RECEPTIONIST);
    private final RestaurantRepository restaurants;
    private final StaffRepository staff;
    private final org.springframework.security.crypto.password.PasswordEncoder passwords;
    private final TransactionTemplate transactions;
    private final String email;
    private final String password;
    private final String zone;
    private final Environment environment;

    public DevelopmentSeed(RestaurantRepository restaurants, StaffRepository staff, org.springframework.security.crypto.password.PasswordEncoder passwords, MongoTransactionManager transactionManager,
                           @Value("${APP_DEMO_EMAIL:}") String email, @Value("${APP_DEMO_PASSWORD:}") String password,
                           @Value("${app.time-zone}") String zone, Environment environment) {
        this.restaurants = restaurants;
        this.staff = staff;
        this.passwords = passwords;
        this.transactions = new TransactionTemplate(transactionManager);
        this.email = email.strip().toLowerCase(Locale.ROOT);
        this.password = password;
        this.zone = zone;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (LocalDemoAccess.onlineEnabled(environment)) {
            if (restaurants.findBySlug(DEMO_SLUG).isEmpty()) restaurants.insert(demoRestaurant());
            return;
        }
        if (!environment.getProperty("app.demo.seed", Boolean.class, false)) return;
        if (environment.acceptsProfiles(Profiles.of("demo"))) {
            if (LocalDemoAccess.enabled(environment) && restaurants.findBySlug(DEMO_SLUG).isEmpty()) {
                restaurants.insert(demoRestaurant());
            }
            return;
        }
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new IllegalStateException("Set APP_DEMO_EMAIL to a valid address before enabling demo seed data.");
        }
        transactions.executeWithoutResult(transaction -> {
            var restaurant = restaurants.findBySlug(DEMO_SLUG).map(this::verifyExistingDemo)
                    .orElseGet(this::createDemoRestaurant);
            for (var role : DEMO_ROLES) {
                String name = role.name().toLowerCase(Locale.ROOT);
                ensureAccount(restaurant.id(), name + "@demo.dineflex.test", "Demo " + name, role);
            }
        });
    }

    private Restaurant verifyExistingDemo(Restaurant restaurant) {
        boolean demoOwner = staff.findByEmailAndRoleIn(email, java.util.List.of(Role.OWNER))
                .filter(account -> restaurant.id().equals(account.restaurantId()) && account.role() == Role.OWNER)
                .isPresent();
        if (!demoOwner) {
            throw new IllegalStateException("The demo slug is already in use. Check APP_DEMO_EMAIL against the existing demo owner or turn off APP_DEMO_SEED.");
        }
        return restaurant;
    }

    private Restaurant createDemoRestaurant() {
        var restaurant = restaurants.insert(demoRestaurant());
        ensureAccount(restaurant.id(), email, "Demo owner", Role.OWNER);
        return restaurant;
    }

    private Restaurant demoRestaurant() {
        return new Restaurant(null, DEMO_SLUG, Restaurant.DURBIN_BANGLA, true, Restaurant.Settings.defaults(zone), null);
    }

    private void ensureAccount(String restaurantId, String accountEmail, String name, Role role) {
        var existing = staff.findByEmailAndRoleIn(accountEmail, java.util.List.of(role));
        if (existing.isPresent()) {
            var account = existing.get();
            if (!restaurantId.equals(account.restaurantId()) || role != account.role()) {
                throw new IllegalStateException("Demo account email is already assigned: " + accountEmail);
            }
            return;
        }
        if (staff.existsByEmail(accountEmail)) throw new IllegalStateException("Demo account email is already assigned.");
        if (password.length() < 12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Use an APP_DEMO_PASSWORD of at least 12 characters and at most 72 UTF-8 bytes.");
        }
        staff.insert(new Staff(null, restaurantId, accountEmail, name, passwords.encode(password), role, true, Set.of(), null));
    }
}
