package io.aetheris.orchestrator.mission;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
@Entity @Table(name="aetheris_mission_sessions")
public class MissionSessionEntity {
    @Id private UUID id; @Column(nullable=false,length=240) private String title; @Column(nullable=false,length=8000) private String objective; @Enumerated(EnumType.STRING) @Column(nullable=false,length=24) private MissionStatus status; @Column(nullable=false,length=8000) private String taskIdsCsv; @Column(nullable=false) private Instant createdAt; @Column(nullable=false) private Instant updatedAt; @Version private long version;
    /** Verified owner uid, written once at creation (issue #23 practical scope); NULL = historic, never readable over HTTP. */
    @Column(name="owner_identity_uid",updatable=false) private Long ownerIdentityUid;
    /** Organization (org:<id>) the mission belongs to, written once; null = per-user. */
    @Column(name="owner_tenant_key",length=96,updatable=false) private String ownerTenantKey;
    protected MissionSessionEntity(){}
    public MissionSessionEntity(UUID id,String title,String objective){this.id=id;this.title=title;this.objective=objective;this.status=MissionStatus.ACTIVE;this.taskIdsCsv="";this.createdAt=Instant.now();this.updatedAt=createdAt;}
    public UUID getId(){return id;} public String getTitle(){return title;} public String getObjective(){return objective;} public MissionStatus getStatus(){return status;} public Instant getCreatedAt(){return createdAt;} public Instant getUpdatedAt(){return updatedAt;} public Set<UUID> getTaskIds(){if(taskIdsCsv.isBlank())return Set.of();return Arrays.stream(taskIdsCsv.split(",")).map(UUID::fromString).collect(Collectors.toCollection(LinkedHashSet::new));}
    void bindVerifiedOwner(long uid,String tenantKey){bindVerifiedOwner(uid);if(tenantKey!=null&&!tenantKey.matches("org:[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Invalid tenant key");ownerTenantKey=tenantKey;}
    boolean createdBy(long uid){return ownerIdentityUid!=null&&ownerIdentityUid==uid;}
    void bindVerifiedOwner(long uid){if(uid<=0)throw new IllegalArgumentException("Owner uid must be positive");if(ownerIdentityUid!=null)throw new IllegalStateException("Mission owner is immutable");ownerIdentityUid=uid;}
    public void attach(UUID taskId){Set<UUID> ids=new LinkedHashSet<>(getTaskIds());ids.add(taskId);taskIdsCsv=ids.stream().map(UUID::toString).collect(Collectors.joining(","));updatedAt=Instant.now();}
    public void status(MissionStatus next){if(status==MissionStatus.COMPLETED||status==MissionStatus.CANCELLED)throw new IllegalStateException("Mission is terminal");status=next;updatedAt=Instant.now();}
}
