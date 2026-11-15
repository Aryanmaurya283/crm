package com.crm.identity;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantRepository extends JpaRepository<Tenant, Integer> {

    Optional<Tenant> findBySlug(String slug);
}
