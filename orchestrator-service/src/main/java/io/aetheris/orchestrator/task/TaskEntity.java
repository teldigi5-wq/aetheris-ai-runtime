package io.aetheris.orchestrator.task;

import io.aetheris.orchestrator.policy.OperationMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "aetheris_tasks")
public class TaskEntity {

    @Id
    private UUID id;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(nullable = false, length = 8000)
    private String commandText;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private TaskState state;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OperationMode mode;

    @Column(length = 120)
    private String activeAgentId;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    /**
     * Ownership metadata. Legacy and internal tasks remain NULL/unbound and
     * are never readable over HTTP. The owner uid and verification time are
     * written exactly once, at creation, from an independently verified
     * Platform Identity token ({@link #bindVerifiedOwner}); they can never be
     * reassigned (updatable = false). The tenant key (org:<id>) is
     * written once at creation from the token's organization; the project key
     * stays database-origin only.
     *
     * No public owner getters: serializing TaskEntity must not expose the
     * ownership tuple.
     */
    @Column(name = "owner_identity_uid", updatable = false)
    private Long ownerIdentityUid;

    @Column(name = "owner_tenant_key", length = 96, updatable = false)
    private String ownerTenantKey;

    @Column(name = "owner_project_key", length = 96, insertable = false, updatable = false)
    private String ownerProjectKey;

    @Column(name = "owner_verified_at", updatable = false)
    private Instant ownerVerifiedAt;

    @Version
    private long version;

    protected TaskEntity() {
    }

    public TaskEntity(UUID id, String title, String commandText, OperationMode mode) {
        this.id = id;
        this.title = title;
        this.commandText = commandText;
        this.mode = mode;
        this.state = TaskState.QUEUED;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    /** Binds a new, not yet persisted task to a verified account. */
    void bindVerifiedOwner(long uid) {
        bindVerifiedOwner(uid, null);
    }

    /** Binds a new task to a verified account and, optionally, its organization (org:<id>). */
    void bindVerifiedOwner(long uid, String tenantKey) {
        if (uid <= 0) throw new IllegalArgumentException("Owner uid must be positive");
        if (ownerIdentityUid != null) throw new IllegalStateException("Task owner is immutable");
        if (tenantKey != null && !tenantKey.matches("org:[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("Invalid tenant key");
        }
        this.ownerIdentityUid = uid;
        this.ownerTenantKey = tenantKey;
        this.ownerVerifiedAt = Instant.now();
    }

    boolean createdBy(long uid) {
        return ownerIdentityUid != null && ownerIdentityUid == uid;
    }

    public UUID getId() { return id; }
    public String getTitle() { return title; }
    public String getCommandText() { return commandText; }
    public TaskState getState() { return state; }
    public OperationMode getMode() { return mode; }
    public String getActiveAgentId() { return activeAgentId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    public void transitionTo(TaskState nextState, String agentId) {
        this.state = nextState;
        this.activeAgentId = agentId;
        this.updatedAt = Instant.now();
    }
}
