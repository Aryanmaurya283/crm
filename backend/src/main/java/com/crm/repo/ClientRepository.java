package com.crm.repo;

import com.crm.domain.Client;
import com.crm.domain.LeadSource;
import com.crm.domain.Stage;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientRepository extends JpaRepository<Client, Long> {

    String SEARCH = """
            select c from Client c join fetch c.owner o
            where (:ownerId is null or o.id = :ownerId)
              and (:stage is null or c.stage = :stage)
              and (:source is null or c.source = :source)
              and (:pattern = '' or lower(c.name) like :pattern escape '!'
                   or lower(coalesce(c.company, '')) like :pattern escape '!'
                   or lower(coalesce(c.email, '')) like :pattern escape '!'
                   or coalesce(c.phone, '') like :pattern escape '!')
            order by c.updatedAt desc
            """;

    /** {@code pattern} must be a lower-cased LIKE pattern escaped with '!', or empty to match everything. */
    @Query(SEARCH)
    List<Client> search(@Param("ownerId") Long ownerId, @Param("stage") Stage stage, @Param("source") LeadSource source,
                        @Param("pattern") String pattern);

    /** The same search, limited to the first page (used by the Ctrl+K quick search). */
    @Query(SEARCH)
    List<Client> search(@Param("ownerId") Long ownerId, @Param("stage") Stage stage, @Param("source") LeadSource source,
                        @Param("pattern") String pattern, Pageable page);

    @Query("select c from Client c join fetch c.owner where c.id = :id")
    Optional<Client> findWithOwner(@Param("id") Long id);

    /** Existing emails (lower-cased) and phone numbers, for duplicate detection during import. */
    @Query("select lower(c.email) from Client c where c.email is not null")
    List<String> allEmails();

    @Query("select c.phone from Client c where c.phone is not null")
    List<String> allPhones();
}
