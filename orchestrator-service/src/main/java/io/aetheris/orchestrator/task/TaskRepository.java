package io.aetheris.orchestrator.task;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRepository extends JpaRepository<TaskEntity, UUID> {
    List<TaskEntity> findTop50ByOrderByUpdatedAtDesc();
    List<TaskEntity> findByStateIn(Collection<TaskState> states);

    /**
     * Data-level exact owner+tenant+project filter, NOT an authorization
     * decision. Caller must separately verify signed principal, live tenant
     * and project membership, session freshness/revocation and task access.
     * Do not expose this method through ownerless HTTP routes.
     */
    @Query("""
        select t from TaskEntity t
         where t.id = :id and t.ownerIdentityUid = :uid
           and t.ownerTenantKey = :tenant and t.ownerProjectKey = :project
           and t.ownerVerifiedAt is not null
        """)
    Optional<TaskEntity> findScopedBoundTask(@Param("id") UUID id,
                                            @Param("uid") long uid,
                                            @Param("tenant") String tenant,
                                            @Param("project") String project);

    /** Still data filtering only; not an authenticated list endpoint. */
    List<TaskEntity> findTop50ByOwnerIdentityUidAndOwnerTenantKeyAndOwnerProjectKeyAndOwnerVerifiedAtIsNotNullOrderByUpdatedAtDesc(
            long uid, String tenant, String project);

    /** Owner-scoped list for the verified HTTP caller (issue #23 practical scope). */
    List<TaskEntity> findTop50ByOwnerIdentityUidAndOwnerVerifiedAtIsNotNullOrderByUpdatedAtDesc(Long uid);

    /** Owner-scoped lookup; unbound (historic) tasks never match. */
    Optional<TaskEntity> findByIdAndOwnerIdentityUidAndOwnerVerifiedAtIsNotNull(UUID id, Long uid);

    /** Organization scope: the org's tasks plus the caller's own pre-organization tasks. */
    @org.springframework.data.jpa.repository.Query("""
            select t from TaskEntity t
             where t.ownerVerifiedAt is not null
               and (t.ownerTenantKey = :tenant
                    or (t.ownerTenantKey is null and t.ownerIdentityUid = :uid))
             order by t.updatedAt desc
            """)
    List<TaskEntity> findVisibleInTenant(@org.springframework.data.repository.query.Param("uid") Long uid,
                                         @org.springframework.data.repository.query.Param("tenant") String tenant,
                                         org.springframework.data.domain.Pageable page);

    /** Project label inside one organization; never matches tasks of another tenant. */
    @org.springframework.data.jpa.repository.Query("""
            select t from TaskEntity t
             where t.ownerVerifiedAt is not null
               and t.ownerTenantKey = :tenant and t.ownerProjectKey = :project
             order by t.updatedAt desc
            """)
    List<TaskEntity> findVisibleInTenantProject(@org.springframework.data.repository.query.Param("tenant") String tenant,
                                                @org.springframework.data.repository.query.Param("project") String project,
                                                org.springframework.data.domain.Pageable page);

    @org.springframework.data.jpa.repository.Query("""
            select t from TaskEntity t
             where t.id = :id and t.ownerVerifiedAt is not null
               and (t.ownerTenantKey = :tenant
                    or (t.ownerTenantKey is null and t.ownerIdentityUid = :uid))
            """)
    Optional<TaskEntity> findVisibleInTenant(@org.springframework.data.repository.query.Param("id") UUID id,
                                             @org.springframework.data.repository.query.Param("uid") Long uid,
                                             @org.springframework.data.repository.query.Param("tenant") String tenant);
}
