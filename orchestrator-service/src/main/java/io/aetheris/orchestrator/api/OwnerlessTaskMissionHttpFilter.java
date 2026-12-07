package io.aetheris.orchestrator.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Task and mission HTTP boundary (issue #23, practical scope).
 *
 * Every task/mission request must carry exactly one Platform Identity bearer
 * token that {@link OwnerTokenVerifier} independently verifies, with
 * {@code orchestrator:read} for GET/HEAD and {@code orchestrator:write}
 * otherwise. The verified uid is handed to the controllers, which scope every
 * query by it. Supplied owner/user headers, API keys and query parameters are
 * never trusted. Anything else (no verifier, missing, malformed, forged,
 * expired, wrong audience or scope) gets the same non-leaking 404 as before.
 *
 * Constructed without a verifier (tests, or no secret configured), the
 * filter keeps the previous unconditional containment. Internal service
 * operations are not affected. Historic ownerless tasks stay invisible
 * because the controllers only read rows bound to the verified uid.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class OwnerlessTaskMissionHttpFilter extends OncePerRequestFilter {
    /** Request attribute holding the verified owner uid (a {@code Long}). */
    public static final String VERIFIED_OWNER_UID = OwnerlessTaskMissionHttpFilter.class.getName() + ".ownerUid";
    /** Request attribute holding the verified owner's organization (VerifiedOwner record). */
    public static final String VERIFIED_OWNER = OwnerlessTaskMissionHttpFilter.class.getName() + ".owner";
    private static final String TASK_ROOT = "/api/orchestrator/tasks";
    private static final String MISSION_ROOT = "/api/orchestrator/missions";

    private final OwnerTokenVerifier verifier;

    /** Unconditional containment: every protected request is denied. */
    public OwnerlessTaskMissionHttpFilter() {
        this.verifier = null;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OwnerlessTaskMissionHttpFilter(org.springframework.beans.factory.ObjectProvider<OwnerTokenVerifier> verifier) {
        OwnerTokenVerifier available = verifier.getIfAvailable();
        this.verifier = available != null && available.enabled() ? available : null;
    }

    static boolean isProtected(String path) {
        return boundary(path, TASK_ROOT) || boundary(path, MISSION_ROOT);
    }

    private static boolean boundary(String path, String prefix) {
        if (path == null || !path.startsWith(prefix)) return false;
        if (path.length() == prefix.length()) return true;
        char delimiter = path.charAt(prefix.length());
        return delimiter == '/' || delimiter == ';';
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain)
            throws ServletException, IOException {
        // ServletPath is the mapped, decoded path; the raw request URI is
        // checked as well to prevent proxy/context-path disagreement.
        String context = request.getContextPath();
        String raw = request.getRequestURI();
        String contextRelative = raw != null && context != null
            && raw.startsWith(context) ? raw.substring(context.length()) : raw;
        // Some servlet mappings expose a decoded route in pathInfo even
        // when both the servletPath and raw encoded URI hide its prefix.
        // Containment is unconditional until durable ownership is certified.
        if (isProtected(request.getServletPath())
                || isProtected(request.getPathInfo())
                || isProtected(contextRelative)) {
            OwnerTokenVerifier.VerifiedOwner owner = verifiedOwner(request);
            Long ownerUid = owner == null ? null : owner.uid();
            if (ownerUid == null) {
                response.setHeader("Cache-Control", "no-store");
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            request.setAttribute(VERIFIED_OWNER_UID, ownerUid);
            request.setAttribute(VERIFIED_OWNER, owner);
            response.setHeader("Cache-Control", "no-store");
        }
        chain.doFilter(request, response);
    }

    private OwnerTokenVerifier.VerifiedOwner verifiedOwner(HttpServletRequest request) {
        if (verifier == null) {
            return null;
        }
        java.util.Enumeration<String> values = request.getHeaders("Authorization");
        if (values == null || !values.hasMoreElements()) {
            return null;
        }
        String header = values.nextElement();
        if (values.hasMoreElements() || header == null || !header.startsWith("Bearer ")) {
            return null; // exactly one bearer credential
        }
        String required = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())
            ? "orchestrator:read" : "orchestrator:write";
        return verifier.verify(header.substring("Bearer ".length()).trim())
            .filter(owner -> owner.scopes().contains(required))
            .orElse(null);
    }
}
