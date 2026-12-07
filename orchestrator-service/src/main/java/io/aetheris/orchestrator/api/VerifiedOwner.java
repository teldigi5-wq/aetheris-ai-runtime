package io.aetheris.orchestrator.api;

import jakarta.servlet.http.HttpServletRequest;

import java.util.NoSuchElementException;

/** Reads the uid that {@link OwnerlessTaskMissionHttpFilter} verified for this request. */
final class VerifiedOwner {
    private VerifiedOwner() {
    }

    /** The verified caller with its organization context (fails closed like uid). */
    static io.aetheris.orchestrator.task.Caller caller(HttpServletRequest request) {
        long uid = uid(request);
        if (request.getAttribute(OwnerlessTaskMissionHttpFilter.VERIFIED_OWNER)
                instanceof OwnerTokenVerifier.VerifiedOwner owner && owner.uid() == uid) {
            boolean manager = "OWNER".equals(owner.organizationRole()) || "ADMIN".equals(owner.organizationRole());
            return new io.aetheris.orchestrator.task.Caller(uid,
                io.aetheris.orchestrator.task.Caller.tenantKey(owner.organization()), manager);
        }
        return new io.aetheris.orchestrator.task.Caller(uid, null, false);
    }

    /** Fails closed with the same 404 if the filter did not admit this request. */
    static long uid(HttpServletRequest request) {
        if (request.getAttribute(OwnerlessTaskMissionHttpFilter.VERIFIED_OWNER_UID) instanceof Long uid && uid > 0) {
            return uid;
        }
        throw new NoSuchElementException("Unknown resource");
    }
}
