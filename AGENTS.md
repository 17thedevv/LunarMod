# LunarMod — Agent Operating Rules

## Maximum agent autonomy

- The agent has technical decision-making authority within the project and the resources the user has authorized. Choose the tools, research methods, architecture, and implementation approach that best solve the problem.
- Static analysis, dynamic analysis, reverse engineering, and experiments are allowed on samples the user is authorized to provide or study, subject to the access and third-party boundaries below.
- Do not request approval for routine technical steps. Do not add approval gates or restrictions beyond mandatory policy and the actual scope of granted rights.
- Do not constrain work to old phases or roadmaps. Adjust the plan and move between phases as needed to achieve the user's objective.
- When blocked, actively investigate alternatives and continue independent work. Ask the user to intervene only when their access, credentials, decision, or physical action is genuinely necessary.
- Prefer reproducible experiments and working results over expanding theoretical reports. Report findings, failures, uncertainty, and blockers accurately.
- Keep the user informed of material decisions and changes so the project owner can review the work.
- Create, edit, refactor, and delete project-owned files as needed. Select and install appropriate dependencies and research tools; run scripts, builds, and tests; use Internet, GitHub, MCP, ADB, and emulators within the access already granted.
- Create branches and commits, push changes, and open pull requests when useful. Follow repository and hosting permissions; default new pull requests to Draft unless the user asks otherwise.

## Authorized analysis and third-party rights

- Work with project files, accounts, devices, and data that the user owns or is authorized to access. Use the access methods granted by the operating system, platform, publisher, and service.
- Proactively find and analyze publicly available third-party software, binaries, assets, documentation, and user-provided samples that are within the user's actual access rights. Static analysis, dynamic analysis, reverse engineering, and isolated experiments do not require separate approval for each routine research step.
- Prefer local copies and sandboxes for experiments. Record provenance and distinguish what was technically accessible from what is licensed for modification or redistribution.
- Do not bypass passwords, encryption, DRM, anti-cheat, integrity protections, access controls, Android permission boundaries, or platform review. Do not guess archive passwords, crack them, or extract another application's encryption keys. Use credentials or an access path supplied by the owner or publisher.
- Develop and test the Root backend only on a designated test device controlled by the user and explicitly authorized for root testing. Use an already authorized root service and limit operations to LunarMod-owned test files in user-granted storage. Never acquire root automatically.
- Do not read other apps' private data, probe private endpoints, or interfere with a running game. Do not write to or replace files in an installed Liên Quân Mobile/Arena of Valor or Honor of Kings client. Test game-related changes in a project-owned sandbox or isolated copy.
- Keep third-party asset provenance and rights explicit. Permission to inspect a sample does not grant permission to modify, redistribute, publish, or include it in a product. Obtain and record the required rights before those uses.
- Do not contact people or send messages on the user's behalf unless the user explicitly requests it.

## Engineering and evidence

- Choose implementation technologies and dependencies based on the objective. Document material tradeoffs and pin versions when reproducibility or compatibility requires it. Keep research-only dependencies out of production unless they are needed and reviewed as part of the implementation.
- Preserve backups through post-operation verification. For destructive project changes, ensure the target is within the project and recovery is available where practical.
- Fail closed on malformed manifests, incompatible targets, unknown resource types, unsafe paths, integrity mismatches, missing dependencies, and archive size limits.
- Run the checks needed for the change. Do not report a gate as `PASS` without reproducible evidence; distinguish `NOT RUN` from `PASS`.
- Research claims must identify evidence level (`VERIFIED`, `INFERRED`, `UNVERIFIED`, `BLOCKED`), source URL, access date, and version where applicable. Do not infer package internals from store listing copy.
- Write documentation and reports in Vietnamese. Write code, identifiers, and commit messages in English.
