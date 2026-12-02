# Đặc tả LunarMod Asset Package v1

## 1. Container

ZIP, tên entry UTF-8, manifest bắt buộc `manifest.json` ở root. Một manifest, chỉ chứa file được khai báo trong `resources`. V1 từ chối symlink, encrypted entry, nested archive, duplicate normalized path và executable.

## 2. Manifest

```json
{
  "packageId": "example.synthetic.skin-blue",
  "schemaVersion": 1,
  "packageVersion": "1.0.0",
  "targetId": "sandbox-demo",
  "compatibleTargetVersions": ["1.0.0", "1.1.0"],
  "minimumAndroidApi": 23,
  "resources": [{
    "id": "texture-blue",
    "path": "resources/blue.texture",
    "type": "TEXTURE",
    "sizeBytes": 12,
    "sha256": "<64 lowercase hex characters>",
    "dependencies": []
  }],
  "provenance": {
    "creator": "LunarMod synthetic fixture",
    "owner": "LunarMod project",
    "sourceUri": "https://example.invalid/synthetic",
    "authorizationRef": "self-created-fixture"
  },
  "license": {
    "spdxId": "CC0-1.0",
    "termsUri": "https://creativecommons.org/publicdomain/zero/1.0/"
  }
}
```

Sample metadata is fixture-only and is not an authorization statement.

## 3. Required validation rules

| Field | Rule |
|---|---|
| `packageId` | ASCII `[a-z0-9][a-z0-9._-]{2,127}`, catalog-unique. |
| `schemaVersion` | Integer exactly `1`; reject missing/noninteger/unsupported. |
| `packageVersion` | Numeric `major.minor.patch`; prerelease/build metadata not supported in v1. |
| `targetId` | ASCII `[a-z0-9][a-z0-9._-]{2,127}`; exact match to caller-supplied authorized target. |
| `compatibleTargetVersions` | Nonempty array of unique semantic versions; current target must exactly match. |
| `minimumAndroidApi` | Integer 23–100; runtime API must be greater or equal. |
| `resources` | Nonempty; <= 1,000 entries; total expanded <= 256 MiB; each resource <= 64 MiB. |
| `resource.id` | ASCII `[a-z0-9][a-z0-9._-]{0,127}`, unique. |
| `resource.path` | Relative POSIX path <= 240 chars; segments `[A-Za-z0-9._-]+`; reject empty, `.`, `..`, absolute/drive prefix, backslash, NUL and case-fold collision. Destination derives under target-owned `resources/`, never uses arbitrary absolute target path. |
| `resource.type` | One of `MODEL`, `TEXTURE`, `MATERIAL`, `ANIMATION`, `EFFECT`, `AUDIO`, `METADATA`. |
| `sizeBytes` | Integer 0–64 MiB and equals actual bytes after extraction. |
| `sha256` | Exactly 64 lowercase hex characters; equals digest of archive entry and installed file. |
| `dependencies` | Unique known resource IDs; every dependency exists; graph is acyclic. |
| provenance `creator`, `owner` | Nonempty trimmed strings <= 200 chars. |
| `sourceUri` | Absolute HTTPS URL. `example.invalid` permitted only in fixtures. |
| `authorizationRef` | Nonempty <= 256 chars; production requires auditable written permission. Fixture placeholder is test-only. |
| `license.spdxId` | Known SPDX ID or `LicenseRef-[A-Za-z0-9.-]+`; reject `NOASSERTION`, empty or unknown identifiers. PoC uses fixture allow-list. |
| `termsUri` | HTTPS URL or auditable internal license record, <= 2,048 chars. |

Archive limits: <= 256 MiB stored, <= 1,000 entries, manifest <= 1 MiB, entry count and expanded bytes enforced during streaming (not trusting ZIP metadata). Reject encryption, malformed central directory, unsupported compression, duplicate names and path traversal. Free space before mutation must cover staging + backup + expansion + 10 MiB safety margin.

## 4. Rejection behavior

- Target ID/version/API mismatch → `INCOMPATIBLE_TARGET`, no target mutation.
- Missing resource or mismatch in declared size/hash → `INTEGRITY_FAILURE` / `MISSING_RESOURCE`.
- Unknown schema/type/license or dependency cycle → `UNSUPPORTED_SCHEMA` / `UNSUPPORTED_RESOURCE_TYPE` / `INVALID_MANIFEST`.
- Traversal, duplicate, too many entries or size overflow → `UNSAFE_ARCHIVE` / `SIZE_LIMIT_EXCEEDED`.
- Permission/capacity/replace failure → journal retained, rollback attempted and distinct structured error returned.

## 5. Authenticity boundary

SHA-256 checks equality with the manifest; it does not authenticate the manifest. V1 has no author signature. Before distribution, add a detached signature over canonical manifest/resource digests, trusted key rotation/revocation and secure transport. HTTPS or a digest is not authorization.

## 6. Synthetic fixtures

`fixtures/valid/synthetic-valid.lmpkg` is a self-created ZIP with text content, not a game asset. `fixtures/invalid/` contains deliberately invalid manifest/hash/path/dependency/schema packages. All fixtures are synthetic.
