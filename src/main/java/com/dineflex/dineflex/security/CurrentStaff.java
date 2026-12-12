package com.dineflex.dineflex.security;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.Staff;
import com.dineflex.dineflex.repository.StaffRepository;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Arrays;

@Service
public class CurrentStaff {
    private final StaffRepository staff;

    public CurrentStaff(StaffRepository staff) {
        this.staff = staff;
    }

    public Staff require(Role... roles) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw Problem.denied();
        }
        if (authentication.getPrincipal() instanceof LocalDemoAccess.Operator operator) {
            if (hasRole(operator.account(), roles)) return operator.account();
            throw Problem.denied();
        }
        if (!(authentication.getPrincipal() instanceof StaffPrincipal principal)) throw Problem.denied();
        return staff.findByIdAndRoleIn(principal.id(), java.util.List.of(Role.values()))
                .filter(Staff::active)
                .filter(account -> account.version().equals(principal.version()))
                .filter(account -> hasRole(account, roles))
                .orElseThrow(Problem::denied);
    }

    private boolean hasRole(Staff account, Role[] roles) {
        return roles.length == 0 || Arrays.asList(roles).contains(account.role());
    }
}
