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


## Supported Android file access methods and boundaries

- Researching and implementing Android-supported, user-authorized file access backends — including Storage Access Framework (SAF), Shizuku, ADB (USB and Wireless Debugging with authenticated pairing), and Root on devices already rooted by the user — is permitted using documented Android APIs, protocols, and user-granted permissions.
- Do not prohibit a documented technology or equate it with vulnerability exploitation merely because it can perform privileged operations; evaluate concrete behavior against user authorization, destination scope, and OS/application boundaries.
- Separate three control layers cleanly in implementation and diagnostics:
  1. **LunarMod internal policy** (`POLICY_DENIED` / `IMPLEMENTATION`): path syntax, traversal prevention, and scope hygiene. Never misclassify internal policy rejections as OS `SCOPED_STORAGE`.
  2. **Backend access permissions** (`PERMISSION`): whether the selected backend is installed, running, and granted user authorization.
  3. **OS protection mechanisms** (`ACCESS_DENIED` / `SCOPED_STORAGE` / `SELINUX` / `FILESYSTEM`): actual runtime enforcement by Android. Never conclude `SELINUX` solely from `EACCES`/`EPERM` and Enforcing status; report `ACCESS_DENIED` unless corroborated by concrete audit evidence. When a specific operation is restricted by the OS or target app, report that exact operation and cause rather than declaring the entire backend infeasible.
- Always enforce path traversal guards, symlink escape checks (`O_NOFOLLOW`, `lstat`, canonical path boundaries), authorized destination scoping, verified backups, and automatic rollback on failure.
- Never exploit vulnerabilities to escalate privileges, never acquire root automatically, never disable SELinux or interfere with anti-cheat, and never bypass OS access controls or third-party application protection, encryption, or integrity mechanisms.


## Engineering and evidence

- Choose implementation technologies and dependencies based on the objective. Document material tradeoffs and pin versions when reproducibility or compatibility requires it. Keep research-only dependencies out of production unless they are needed and reviewed as part of the implementation.
- Preserve backups through post-operation verification. For destructive project changes, ensure the target is within the project and recovery is available where practical.
- Fail closed on malformed manifests, incompatible targets, unknown resource types, unsafe paths, integrity mismatches, missing dependencies, and archive size limits.
- Run the checks needed for the change. Do not report a gate as `PASS` without reproducible evidence; distinguish `NOT RUN` from `PASS`.
- Research claims must identify evidence level (`VERIFIED`, `INFERRED`, `UNVERIFIED`, `BLOCKED`), source URL, access date, and version where applicable. Do not infer package internals from store listing copy.
- Write documentation and reports in Vietnamese. Write code, identifiers, and commit messages in English.
