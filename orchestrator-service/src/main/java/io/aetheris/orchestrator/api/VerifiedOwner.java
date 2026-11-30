package io.aetheris.orchestrator.api;

import jakarta.servlet.http.HttpServletRequest;

import java.util.NoSuchElementException;

/** Reads the uid that {@link OwnerlessTaskMissionHttpFilter} verified for this request. */
final class VerifiedOwner {
    private VerifiedOwner() {
    }

    /** Fails closed with the same 404 if the filter did not admit this request. */
    static long uid(HttpServletRequest request) {
        if (request.getAttribute(OwnerlessTaskMissionHttpFilter.VERIFIED_OWNER_UID) instanceof Long uid && uid > 0) {
            return uid;
        }
        throw new NoSuchElementException("Unknown resource");
    }
}
