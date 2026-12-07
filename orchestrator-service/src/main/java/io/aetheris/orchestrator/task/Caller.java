package io.aetheris.orchestrator.task;

/**
 * The verified account behind an HTTP request: its uid, the tenant key of its
 * active organization ({@code org:<id>}, or null for tokens without an
 * organization) and whether it is an organization OWNER/ADMIN.
 */
public record Caller(long uid, String tenantKey, boolean manager) {
    public Caller {
        if (uid <= 0) throw new IllegalArgumentException("uid must be positive");
    }

    public static String tenantKey(Long organizationId) {
        return organizationId == null ? null : "org:" + organizationId;
    }
}
