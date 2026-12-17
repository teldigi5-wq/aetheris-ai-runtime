"""Instant logout on the runtime's direct port: exact-source safety gate.

Follows platform #487 (Gateway) and #495 (User, Audit). Identity writes a
per-account not-before cutoff in Redis; the runtime must honor it for the
owner tokens it verifies itself.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
API = ROOT / "orchestrator-service/src/main/java/io/aetheris/orchestrator/api"
KEY_PREFIX = "aetheris:auth:not-before:"


class RuntimeSessionCutoff(unittest.TestCase):
    def test_filter_requires_a_lookup_when_owner_tokens_are_enabled_and_fails_closed(self):
        src = (API / "OwnerlessTaskMissionHttpFilter.java").read_text()
        self.assertIn("SessionCutoffLookup", src)
        self.assertIn("SC_SERVICE_UNAVAILABLE", src)
        self.assertRegex(src, r"IllegalStateException\([^)]*(cutoff|revocation)")
        for forbidden in ("session-cutoff.enabled", "revocation-enabled", "aetheris.session"):
            self.assertNotIn(forbidden, src)
        # Decided right after the token is verified, before the scope check.
        self.assertLess(src.index("cutoffs.notBefore("), src.index("owner.scopes().contains(required)"))

    def test_verified_owner_carries_the_signed_issued_at(self):
        src = (API / "OwnerTokenVerifier.java").read_text()
        self.assertIn("long issuedAt", src)
        self.assertIn("issued.toInstant().getEpochSecond()", src)

    def test_redis_lookup_shares_the_identity_key_and_never_caches(self):
        src = (API / "RedisSessionCutoffLookup.java").read_text()
        self.assertIn(f'"{KEY_PREFIX}"', src)
        self.assertIn("StringRedisTemplate", src)
        self.assertIn("Long.parseLong", src)  # malformed value raises -> denied
        for cache in ("@Cacheable", "ConcurrentHashMap", "Caffeine", "Map<"):
            self.assertNotIn(cache, src)

    def test_redis_dependency_and_short_command_timeout(self):
        self.assertIn("spring-boot-starter-data-redis", (ROOT / "orchestrator-service/pom.xml").read_text())
        yml = (ROOT / "orchestrator-service/src/main/resources/application.yml").read_text()
        self.assertIn("SPRING_DATA_REDIS_HOST", yml)
        match = re.search(r"timeout: (\d+)ms", yml)
        self.assertIsNotNone(match)
        self.assertLessEqual(int(match.group(1)), 1000)


if __name__ == "__main__":
    unittest.main()
