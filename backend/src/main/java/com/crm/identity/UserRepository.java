package com.crm.identity;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Tenant-filtered automatically (see TenantScoped): every query only sees the current tenant's users. */
public interface UserRepository extends JpaRepository<User, Long> {

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findByEmail(String email);

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email)")
    boolean emailTaken(String email);

    List<User> findAllByOrderByNameAsc();

    List<User> findByTeamIdInOrderByNameAsc(Collection<Long> teamIds);

    @Query("select u.id from User u where u.teamId in :teamIds")
    List<Long> idsInTeams(Collection<Long> teamIds);

    /**
     * Locks the active users with this role until the transaction ends. Used so two admins demoting
     * each other at the same moment cannot leave the company with no admin.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.role = :role and u.active = true")
    List<User> lockActiveByRole(Role role);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.lastLoginAt = :at where u.id = :id")
    void recordLogin(long id, Instant at);

    /** Re-hashes with the current algorithm without ending sessions or bumping the version. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.passwordHash = :hash where u.id = :id")
    void updatePasswordHash(long id, String hash);
}
