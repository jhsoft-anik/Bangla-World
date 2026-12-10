---
name: Android Release
description: Build and release JO Land APKs via GitHub Actions — signing, versioning, in-app updater, and the big-batch update policy that conserves Actions minutes. Use before any push that should produce an APK.
---

# Android Release (GitHub Actions)

## Pipeline

`.github/workflows/build-and-release.yml` on every push to `main`:
JDK 21 → Android SDK 36.1 → Gradle 9.3.1 → `assembleDebug` → unit tests →
versioned APK artifact → GitHub Release with APK. There is no local Android
SDK in this environment; CI is the compiler and test runner.

## Signing (critical)

- Debug builds are signed with the keystore from the
  `DEBUG_KEYSTORE_BASE64` GitHub Secret (stable across builds, so releases
  install as updates over each other). The workflow step order is:
  Secret → repo `debug.keystore.base64` → generate ephemeral.
- **Never rotate this key casually.** A different key breaks in-place
  updates for every installed user. Local backup lives outside the repo at
  `/storage/emulated/0/Game Own/bangla-world-debug.keystore` — never commit,
  share, or delete it. `.gitignore` already excludes `debug.keystore`/`.env`.

## Versioning

- `VERSION_CODE = 10000 + run_number`, `VERSION_NAME = 2.0.<run_number>`
  (offset so the new repo's releases always beat the old repo's 1.0.x for
  both Android and the in-app `GitHubUpdater` version comparison).
- A failed run still consumes its run number (tags jump) — harmless.
- Tag and APK name come from the workflow (`v<version>`, `JOLand-<tag>.apk`).
- The in-app updater reads `DEFAULT_GITHUB_REPO` baked in at build time
  (`-PgithubRepo=${{ github.repository }}`) and checks
  `releases/latest` — so the APK asset must be attached to a non-draft,
  non-prerelease Release with a higher version name.

## Big-batch policy (user's explicit rule)

- GitHub Actions minutes are a limited budget. **Do not push per small fix.**
  Accumulate a full phase locally (multiple related changes), review for
  compile/test risks, then push once and build once.
- Compile-risk review before pushing: every maths import present, exhaustive
  `when` branches updated for new enum values, test expectations that assert
  strings/counts updated in the same commit as the change (e.g. app-name test).
- If CI fails, read the failed-step log (`gh run view <id> --log-failed`),
  fix *all* errors of that class in one follow-up commit, push once.
- Watch builds without polling excessively (`gh run watch --exit-status`,
  interval ≥ 20 s); a connection abort during watch is not a build failure —
  re-check with `gh run view`.

## Repo hygiene

- Fresh-repo history is fine; never force-push. Keep `.env`, keystores and
  build dirs out (`git status` check + staged-blob verification on sdcard,
  see the `jo-land-game-dev` skill rule 9).
- Single files under GitHub's 100 MB limit; prefer curated assets and
  on-demand packs over shipping every raw pack file in the APK.
