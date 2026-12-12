# Engineering rules for LunarMod

## Autonomy and scope

- Complete the user's requested work end to end. Do not require a separate phase approval for local research, experiments, implementation, or reversible changes that are necessary for the current objective.
- Treat authorization already given in the conversation as persistent. Continue useful work without asking again for routine steps or preferences that can be inferred from the task.
- Use judgment for ordinary local changes. Ask only when required credentials or missing input block progress, or before irreversible/destructive actions and external side effects such as publishing, merging, contacting people, or spending money.
- The user has authorized Phase 2.7 and direct-client asset research, including static analysis of the supplied mod archive and the installed DN Turbo APK.
- Continue across project phases when needed to fulfill the active objective. Production changes are allowed when the user requests an outcome that requires them; keep them reviewable and commit locally.

## Research data and game boundaries

- Research may inspect user-provided files and copies of official game clients that the user is authorized to access, using ordinary documented operating-system and Android permissions. Record source, version, access date, and hashes where practical.
- Third-party assets supplied for technical research may be inventoried and analyzed locally. This does not grant permission to redistribute, publish, or ship them in LunarMod. Keep provenance and license status explicit.
- Do not guess or crack archive passwords, extract encryption keys from another app, defeat DRM, anti-cheat, integrity checks, or access controls, or cross Android permission boundaries. Use a password or access path provided by the asset owner or publisher.
- Do not read private app data, use root, probe private endpoints, or interfere with a running game. Do not write to or replace files in an installed Liên Quân Mobile/Arena of Valor or Honor of Kings client. Test modifications only in a project-owned sandbox or another isolated copy that cannot affect a live installation.
- Publisher authorization, asset rights, and platform distribution approval remain separate requirements. Record written evidence before distributing or publishing assets or a game-integrated build.

## Engineering and evidence

- Use synthetic, self-created, or properly licensed assets for production packages. Include provenance and license fields in every package.
- Kotlin/JVM research experiments should stay isolated and dependency-light. Add tools or libraries when they materially advance the active task; document the reason and pin versions in the isolated research environment.
- Fail closed on malformed manifests, incompatible targets, unknown resource types, unsafe paths, integrity mismatches, missing dependencies, and archive size limits.
- Preserve backups through post-operation verification. Interrupted transactions must leave enough journal and backup data for explicit recovery.
- Do not report a gate as PASS without reproducible evidence. Distinguish `NOT RUN` from `PASS`.
- Research claims must identify evidence level (`VERIFIED`, `INFERRED`, `UNVERIFIED`, `BLOCKED`), source URL, access date, and version where applicable. Do not infer package internals from store listing copy.
- Write documentation and reports in Vietnamese. Write code, identifiers, and commit messages in English.
- Do not push to any remote. Commit completed milestones locally when Git is initialized.
