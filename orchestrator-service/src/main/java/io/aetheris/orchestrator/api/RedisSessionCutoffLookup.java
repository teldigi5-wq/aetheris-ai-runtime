package io.aetheris.orchestrator.api;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis {@link SessionCutoffLookup}. The key format is shared with Identity's
 * RedisSessionCutoffs, the Gateway, User and Audit. Blocking, bounded by the
 * Redis command timeout in application.yml, and never cached. A missing key
 * means "no cutoff"; a malformed value raises, which the filter turns into a
 * denial.
 */
@Component
public class RedisSessionCutoffLookup implements SessionCutoffLookup {
    static final String KEY_PREFIX = "aetheris:auth:not-before:";

    private final StringRedisTemplate redis;

    public RedisSessionCutoffLookup(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public long notBefore(long accountId) {
        String value = redis.opsForValue().get(KEY_PREFIX + accountId);
        return value == null ? 0L : Long.parseLong(value);
    }
}
