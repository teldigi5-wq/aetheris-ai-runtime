<div align="center">

# Aetheris AI Runtime

**A policy-governed AI orchestration runtime: models propose, deterministic policy decides.**

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.3-6DB33F?logo=springboot&logoColor=white)
![Python](https://img.shields.io/badge/Python-3.11+-3776AB?logo=python&logoColor=white)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)
![License](https://img.shields.io/badge/License-Apache_2.0-blue)

[Overview](#overview) · [Architecture](#architecture) · [Getting started](#getting-started) · [Challenges](#engineering-challenges-and-how-we-solved-them) · [Roadmap](#roadmap) · [Truth boundaries](#certification-and-truth-boundaries)

</div>

---

## Overview

Aetheris AI Runtime is the AI side of the [Aetheris Platform](https://github.com/teldigi5-wq/aetheris-platform). It hosts mission and tool orchestration, reasoning controls, a least-privilege Windows workstation agent and a quantitative research engine.

It follows one design rule:

> Models and reasoning workers may **propose** actions. Deterministic policy, approval and verification boundaries stay **authoritative**. High-risk, destructive, privileged, public or financial actions need the right policy path, and an `ALLOW` decision means only that an action is *eligible*, not that it ran successfully.

This repository is the **source owner** for runtime components extracted from `aetheris-platform`. The platform consumes it through versioned contracts and a pinned certification reference rather than carrying duplicate source.

## Components

| Component | Stack | Purpose | Truth boundary |
|---|---|---|---|
| [`orchestrator-service`](orchestrator-service/) | Java 21, Spring Boot, JPA, PostgreSQL | Missions, tasks, tools, planner, approvals, memory, MCP and connectors, scheduler, governance | Eligibility or approval does not prove execution success |
| [`workstation-agent`](workstation-agent/) | Java, Windows | Least-privilege OS and browser actions through signed, short-lived command envelopes | Physical owner-PC validation is `BLOCKED_PENDING_HARDWARE` |
| [`aetheris-reasoning`](aetheris-reasoning/) | Python | Meta-reasoning, verifier and critic checks, simulation gating, tamper-evident decision ledger | Models cannot override deterministic owner policy |
| [`aetheris-quant`](aetheris-quant/) | Python, FastAPI | Market scanning, backtesting and testnet-only futures research | Live-money execution is disabled by policy |

## Architecture

```mermaid
flowchart LR
    subgraph Platform["aetheris-platform"]
        GW[API Gateway]
        ID[Identity Service<br/>signs JWTs]
    end

    subgraph Runtime["aetheris-ai-runtime"]
        OR[Orchestrator Service<br/>missions · tasks · tools · policy]
        RS[Aetheris Reasoning<br/>verifier · critic · ledger]
        WA[Workstation Agent<br/>Windows, 127.0.0.1 only]
        QT[Aetheris Quant<br/>research · testnet]
    end

    PG[(PostgreSQL 16<br/>session ledger · owned resources)]
    LLM[[Model providers]]

    GW -->|verified bearer JWT| OR
    ID -.->|pinned RSA keys · signer epoch| OR
    OR --> PG
    OR --> RS
    RS --> LLM
    OR -->|signed REMOTE envelope · TTL ≤ 60s| WA
    OR --> QT
```

**How a request is authorised.** The orchestrator verifies the Platform-issued JWT itself, using pinned RSA-3072+ keys. It then checks the session JTI, signer epoch, owner membership and workload fence **in a single PostgreSQL authorisation query** before reading or writing any task or mission. Each account sees only its own tasks and missions, and everything else returns 404.

**How a workstation action runs.** The workstation agent accepts only HMAC-signed `REMOTE` envelopes for its own host UUID, with a TTL of at most 60 seconds. Command IDs persist until expiry, so a replay is rejected even after a restart. The signing key is protected with Windows DPAPI.

## Getting started

### Prerequisites

- JDK 21 (the Maven wrapper is included)
- Python 3.11+
- PostgreSQL 16, or Docker for the PG16 integration suites
- Windows with PowerShell, only for packaging the workstation agent

### Build and test

```bash
# Orchestrator (Java)
./mvnw -f orchestrator-service/pom.xml test

# Reasoning and runtime policy tests (Python)
python -m unittest discover -s tests -p 'test_*.py' -v

# Quant engine
cd aetheris-quant
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\Activate.ps1
pip install -r requirements.txt
python -m uvicorn app.main:app --reload             # http://127.0.0.1:8000
```

To run the runtime together with the platform, use the platform's `docker-compose.integration-external.yml` and `tools/load_certified_ai_runtime.sh`. Both are documented in [aetheris-platform](https://github.com/teldigi5-wq/aetheris-platform).

## Engineering challenges and how we solved them

| # | Challenge | How we solved it |
|---|---|---|
| 1 | **Splitting one repository into two without duplicated, drifting source.** | A deterministic extraction bundle (`EXPORT-MANIFEST.json`, `EXTRACTION-PROVENANCE.json`) and a source-removal gate. The platform now pins a **certified runtime SHA** and promotes a new one only after both suites are green. |
| 2 | **Trusting the platform's identity without trusting the network.** A direct port to the runtime must not bypass auth. | The runtime verifies the Platform-signed bearer token itself, using **pinned RSA keys (3072-bit minimum)** for principal, workload and fence keys. Direct-port requests go through the same admission path. |
| 3 | **Revocation races.** A session revoked during a request must not keep reading data. | Session, JTI, signer epoch and membership are checked **in the same PostgreSQL transaction** as the read. Real-TCP tests against PG16 cover concurrent revoke. |
| 4 | **Cross-user leakage of tasks and missions.** | Ownership is persisted per row with workload-fence binding and full owner immutability. Signed two-user HTTP tests prove isolation, and SQL privilege tests prove the writer role has no raw `UPDATE` grant. |
| 5 | **Migrating legacy mission data without a bypass window.** | An operator-only, fail-closed CSV cutover with an **immutable freeze**. The earlier direct-SQL bypass was revoked, and canonical link and event writes are gated on freeze state. |
| 6 | **Event streams leaking payloads.** | Task and mission event headers are bounded SQL projections that carry **no payload**. Global SSE stays disabled until it has an owner-scoped design. |
| 7 | **Over-exposed operational endpoints.** | By default the actuator exposes only `health` and `info`. |
| 8 | **Test fixtures leaking secrets.** | Ephemeral JWT fixture files are created with `0600` permissions before any token is written. |
| 9 | **Autonomous trading research without real-money risk.** | A **two-key gate** (`ENABLE_TESTNET_EXECUTION` and `ENABLE_AUTONOMOUS_TESTNET`), a hard notional cap, exchange-side stop and take-profit orders, Binance time sync with automatic `-1021` retry, and a runtime kill switch. Live money is disabled by policy. |

The full review history for Runtime Security #23 (S0-E6L to S0-E6T) is in [`docs/security/RUNTIME_SECURITY_23_LOG.md`](docs/security/RUNTIME_SECURITY_23_LOG.md).

## Branches and development workflow

| Prefix | Purpose |
|---|---|
| `main` | Certified baseline consumed by the platform |
| `security/*` | Security work, often stacked (for example the S0-E6x series), each with a PG16 proof workflow |
| `feat/*`, `feature/*` | New orchestrator, reasoning, agent and quant capabilities |
| `test/*`, `audit/*` | Real-database, real-HTTP and race proofs |
| `hardening/*`, `fix/*`, `ci/*`, `docs/*` | Hardening, fixes, CI and documentation |

CI includes the build, CodeQL, image provenance, Stage 26 safety and one PostgreSQL 16 workflow per security milestone.

## Certification and truth boundaries

The platform-certified runtime checkpoint is:

`68af39a1115a7330020c18b6e2cb601e66b8f22f`

The platform recorded it as `6_OF_6_SUCCESS` in `architecture/ai-runtime-certification-reference.json` and integrates it through `contracts/ai-runtime-boundary.v1.json`. A later SHA is promoted only after the runtime suite and the platform integration suite are both green.

Certification is deliberately narrower than a production claim:

- Physical owner-PC status is **`BLOCKED_PENDING_HARDWARE`**. Hosted CI does not prove GPU, microphone, browser, Windows/WSL2, thermal or sustained-load behaviour.
- There is **no production-activation claim**, **no registry-publication claim** and **no live-money execution claim**.

## Roadmap

**Delivered**
- [x] Two-repository extraction with a pinned certification reference
- [x] Signed-session, owner-scoped Task and Mission reads and creation on PostgreSQL 16
- [x] Canonical Mission repository and service with a fail-closed CSV cutover
- [x] Reasoning control plane: verifier, critic, simulation gate and decision ledger
- [x] Workstation agent with signed envelopes, replay protection and DPAPI keys
- [x] Quant engine v0.7 with testnet-only autonomy and a kill switch

**Next**
- [ ] Promote the S0-E6 security stack to `main` and advance the platform certification reference
- [ ] Owner-scoped SSE event streaming
- [ ] Immediate revocation propagation from Identity to runtime sessions
- [ ] Physical owner-PC validation (GPU, voice, browser, WSL2)

**Later**
- [ ] Tenant and project scoping above per-user ownership
- [ ] Signed image publication to a registry

## Repository map

```text
orchestrator-service/   Spring Boot orchestrator (missions, tools, policy, memory, MCP)
workstation-agent/      Windows least-privilege agent and packaging scripts
aetheris-reasoning/     Python reasoning control plane
aetheris-quant/         FastAPI quant research and testnet trading
architecture/ configs/  Runtime certification assets
tests/ scripts/         Policy tests and helpers
docs/security/          Security reviews and the Runtime Security #23 log
```

See [`README-EXTRACTION.md`](README-EXTRACTION.md) for extraction provenance.

## License

[Apache License 2.0](LICENSE) © Poojana Kaveesh Sellahewa. Licensing does not change the truth boundaries above.

**Related:** [`teldigi5-wq/aetheris-platform`](https://github.com/teldigi5-wq/aetheris-platform)
