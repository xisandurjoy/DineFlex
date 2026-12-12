package com.dineflex.dineflex.security;

import com.dineflex.dineflex.model.Staff;
import org.springframework.security.core.userdetails.User;

public final class StaffPrincipal extends User {
    private final String id;
    private final Long version;

    public StaffPrincipal(Staff staff) {
        super(staff.email(), staff.passwordHash(), staff.active(), true, true, true,
                org.springframework.security.core.authority.AuthorityUtils.createAuthorityList("ROLE_" + staff.role()));
        this.id = staff.id();
        this.version = staff.version();
    }

    public String id() { return id; }
    public Long version() { return version; }
}
