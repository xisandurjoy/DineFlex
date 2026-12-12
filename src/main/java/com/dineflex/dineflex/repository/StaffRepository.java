package com.dineflex.dineflex.repository;

import com.dineflex.dineflex.model.Staff;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface StaffRepository extends MongoRepository<Staff, String> {
    Optional<Staff> findByEmailAndRoleIn(String email, List<com.dineflex.dineflex.enums.Role> roles);
    Optional<Staff> findByIdAndRoleIn(String id, List<com.dineflex.dineflex.enums.Role> roles);
    boolean existsByEmail(String email);
}
