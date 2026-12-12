package com.dineflex.dineflex.model;

import com.dineflex.dineflex.enums.Role;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;
import java.util.Set;

@Document("users")
public record Staff(@Id String id, String restaurantId, String email, String displayName,
                    String passwordHash, Role role, boolean active, Set<String> restricted, @Version Long version) {
    public Staff {
        restricted = restricted == null ? Set.of() : Set.copyOf(restricted);
    }
}
