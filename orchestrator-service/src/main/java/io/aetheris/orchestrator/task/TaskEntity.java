package io.aetheris.orchestrator.task;

import io.aetheris.orchestrator.policy.OperationMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "aetheris_tasks", indexes = @Index(
        name = "idx_aetheris_tasks_tenant_project", columnList = "owner_tenant_key, owner_project_key"))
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
     * written once at creation from the token's organization. The project key
     * (project:<id>, an Identity project of that organization) is written once
     * at creation too; it is a label that narrows lists and never grants access.
     *
     * No public owner getters: serializing TaskEntity must not expose the
     * ownership tuple. {@link #getProjectId()} is the one deliberate exception:
     * a project id is visible to every member of the organization anyway.
     */
    @Column(name = "owner_identity_uid", updatable = false)
    private Long ownerIdentityUid;

    @Column(name = "owner_tenant_key", length = 96, updatable = false)
    private String ownerTenantKey;

    @Column(name = "owner_project_key", length = 96, updatable = false)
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
        bindVerifiedOwner(uid, tenantKey, null);
    }

    /** As above, plus an optional project (project:<id>) that needs the organization. */
    void bindVerifiedOwner(long uid, String tenantKey, String projectKey) {
        if (uid <= 0) throw new IllegalArgumentException("Owner uid must be positive");
        if (ownerIdentityUid != null) throw new IllegalStateException("Task owner is immutable");
        if (tenantKey != null && !tenantKey.matches("org:[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("Invalid tenant key");
        }
        if (projectKey != null && (tenantKey == null || !projectKey.matches("project:[1-9][0-9]{0,18}"))) {
            throw new IllegalArgumentException("Invalid project key");
        }
        this.ownerIdentityUid = uid;
        this.ownerTenantKey = tenantKey;
        this.ownerProjectKey = projectKey;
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

    /** The Identity project id this task is labelled with, or null. */
    public Long getProjectId() {
        return ownerProjectKey == null ? null : Long.valueOf(ownerProjectKey.substring("project:".length()));
    }

    public void transitionTo(TaskState nextState, String agentId) {
        this.state = nextState;
        this.activeAgentId = agentId;
        this.updatedAt = Instant.now();
    }
}
