package com.crm.repo;

import com.crm.domain.Role;
import com.crm.domain.User;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRole(Role role);

    List<User> findByRoleOrderByName(Role role);

    List<User> findAllByOrderByRoleAscNameAsc();

    /** {@code pattern}: lower-cased LIKE pattern escaped with '!'. */
    @Query("select u from User u where lower(u.name) like :pattern escape '!' or lower(u.email) like :pattern escape '!' order by u.name")
    List<User> search(@Param("pattern") String pattern, Pageable page);
}
