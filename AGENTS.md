# Engineering rules for LunarMod

- Phase 1 authorizes a standalone Android application foundation for synthetic or properly licensed content. Further phases, production distribution, and game integration require explicit authorization.
- Target only synthetic resources and the project-owned sandbox under `experiments/sandbox-target/` or the isolated Android app sandbox. Never read, change, or write to Liên Quân Mobile/Arena of Valor data.
- Do not bypass anti-cheat, access controls, integrity protections, Android permission boundaries, or platform review.
- Treat publisher authorization, asset rights, and Play distribution approval as open requirements until written evidence is recorded.
- Research claims must identify evidence level (`VERIFIED`, `INFERRED`, `UNVERIFIED`, `BLOCKED`), source URL, access date, and version where applicable. Do not infer package internals from store listing copy.
- Use synthetic, self-created, or properly licensed assets only. Keep provenance and license fields in every asset package.
- Kotlin/JVM experiments should remain isolated and dependency-light. Any dependency added must have a documented reason and pinned version.
- Fail closed on malformed manifests, incompatible targets, unknown resource types, unsafe paths, integrity mismatches, missing dependencies, and archive size limits.
- Preserve backups through post-operation verification. Interrupted transactions must leave enough journal and backup data for explicit recovery.
- Do not report a gate as PASS without a reproducible evidence file. Distinguish `NOT RUN` from `PASS`.
- Documentation and reports are written in Vietnamese. Code, identifiers, and commit messages are written in English.
- Do not push to any remote. Commit completed milestones locally when Git is initialized.
