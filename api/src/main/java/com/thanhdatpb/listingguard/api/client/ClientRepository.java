package com.thanhdatpb.listingguard.api.client;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientRepository extends JpaRepository<Client, UUID> {

    interface ConsoleNames {
        String getSlug();
        String getClientName();
        String getAccountName();
    }

    @Query("""
            select c.name as slug, c.displayName as clientName, a.displayName as accountName
            from Client c left join ConsoleAccount a on a.clientId = c.id and a.email = :email
            where c.id = :clientId
            """)
    Optional<ConsoleNames> consoleNames(UUID clientId, String email);

    Optional<Client> findByName(String name);

    List<Client> findAllByOrderByNameAsc();

    @Modifying
    @Query("update Client c set c.displayName = :displayName where c.name = :name")
    int updateDisplayName(@Param("name") String name, @Param("displayName") String displayName);

    /**
     * The client with its row locked until the transaction ends, so that the keys of one client are counted and added one
     * request at a time (the key limit of the console). Needs a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Client c where c.id = :id")
    Optional<Client> findByIdForUpdate(@Param("id") UUID id);

    @Query(value =
            "SELECT EXISTS (SELECT 1 FROM demo_workspace WHERE client_id = :clientId)", nativeQuery = true)
    boolean isDemoWorkspace(@Param("clientId") UUID clientId);
}
