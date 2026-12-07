package io.aetheris.orchestrator.mission;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface MissionSessionRepository extends JpaRepository<MissionSessionEntity,UUID>{List<MissionSessionEntity> findTop100ByOrderByUpdatedAtDesc();
    List<MissionSessionEntity> findTop100ByOwnerIdentityUidOrderByUpdatedAtDesc(Long uid);
    java.util.Optional<MissionSessionEntity> findByIdAndOwnerIdentityUid(UUID id,Long uid);
    @org.springframework.data.jpa.repository.Query("select m from MissionSessionEntity m where m.ownerTenantKey = :tenant or (m.ownerTenantKey is null and m.ownerIdentityUid = :uid) order by m.updatedAt desc")
    List<MissionSessionEntity> findVisibleInTenant(@org.springframework.data.repository.query.Param("uid") Long uid,@org.springframework.data.repository.query.Param("tenant") String tenant,org.springframework.data.domain.Pageable page);
    @org.springframework.data.jpa.repository.Query("select m from MissionSessionEntity m where m.id = :id and (m.ownerTenantKey = :tenant or (m.ownerTenantKey is null and m.ownerIdentityUid = :uid))")
    java.util.Optional<MissionSessionEntity> findVisibleInTenant(@org.springframework.data.repository.query.Param("id") UUID id,@org.springframework.data.repository.query.Param("uid") Long uid,@org.springframework.data.repository.query.Param("tenant") String tenant);}
