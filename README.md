# LunarMod — Phase 0 feasibility research

This repository contains technical feasibility research and isolated proof-of-concept experiments for an Android resource customization concept. It does not implement a consumer product and does not modify any third-party game.

## Scope

- Review Android storage and permission boundaries.
- Specify a signed-off, versioned package format for authorized assets.
- Exercise package validation, staging, backup, replacement, rollback, and recovery against a project-controlled sandbox.
- Assess distribution and authorization blockers.

The current feasibility outcome is **CONDITIONAL GO for the generic sandbox technology only; NO authorization or game compatibility has been established**. See `docs/phase-0/FINAL_REPORT.md`.

## Run the JVM experiment

Prerequisites: JDK 21+, network access for the pinned Gradle distribution and Maven artifacts on first use.

```powershell
cd experiments/asset-engine-poc
./gradlew test
```

The Android storage PoC instructions and device evidence state are in `experiments/storage-poc/README.md`. The project-owned fixture target is `experiments/sandbox-target/`.

## Safety boundary

Only synthetic fixtures are included. Do not point the PoC at a game installation. `AGENTS.md` defines project engineering constraints.

## Project status

Phase 0 research and isolated experiments are complete. The recorded decision is **CONDITIONAL GO** for generic sandbox technology; publisher authorization and content rights remain blocking conditions for any game integration. The JVM suite and Android API 34 emulator test results are in `evidence/`. No physical device was attached; the emulator was started for the test. See `docs/phase-0/FINAL_REPORT.md` for the gate audit and limitations.
