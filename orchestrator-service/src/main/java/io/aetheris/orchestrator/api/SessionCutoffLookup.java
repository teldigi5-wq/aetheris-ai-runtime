package io.aetheris.orchestrator.api;

/**
 * Per-account "not before" cutoff written by Identity on logout and on
 * refresh-token reuse (platform docs/operations/instant-logout.md). A token
 * whose signed {@code iat} is earlier than the cutoff is revoked.
 */
@FunctionalInterface
public interface SessionCutoffLookup {
    /** Epoch seconds, or 0 when the account has no cutoff. Any failure must throw. */
    long notBefore(long accountId) throws Exception;
}
