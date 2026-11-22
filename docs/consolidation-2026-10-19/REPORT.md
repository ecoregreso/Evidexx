# EVIDDEX consolidation — October 19, 2026

`/home/joe/Downloads/EVIDDEX-App` is the primary project. The compatible implemented capabilities from the other EVIDDEX copies are available here. Native recording/storage remains native; browser evidence formats remain in their respective workspaces. No automatic cross-format evidence conversion or resealing was performed.

## Capability map

| Source | Brought into the primary project | Compatibility decision |
| --- | --- | --- |
| `EVIDDEX-App` baseline | Retained native recording, encrypted database/completed media, recovery provenance, V1/V2 seals, atomic exports, durable transcript exports, independent cloud imports, damaged-import repair, persistent integrity observations, progressive backup, manual call documentation and Assistant lifecycle fixes | Used the current working files, including existing uncommitted/untracked repairs; did not reset to Git HEAD |
| `eviddex-android-apk` | Packaged speech-model hash validation, validation/repair of cached models and tokens, 60-second bounded ordinary transcription drain, optional dialer-text context | Ported the additions into the newer engine/service/UI instead of replacing them. Kept 180-second recovery allowances, ownership barriers, pending-on-failure behavior and newer integrity/import fixes |
| `eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)` | Rich desktop/web companion: timelines, transcription tools, reports, Android bridge client, native-cloud readers, authenticated binary read relay, verified desktop backup/readback, shared vault authorization leases and WebAuthn proof handling | Canonical desktop source now lives at the primary project's root; retained native application and cloud configuration |
| `eviddex-android-apk-LATEST` | PIN-encrypted browser storage, master/decoy access, credential changes, durable ordered chunks, final-chunk Stop barrier, recoverable interrupted captures, media/transcript/metadata verification, call documentation, calculator and browser UI | Lives at `offline-vault/`, served at `/offline-vault/` and linked from desktop navigation. Preserved its original database name and seals |
| `eviddex-android-apk (2)` and `SLOTS/eviddex-android-apk-LATEST` | Their browser views and call workflow are represented by the improved encrypted workspace | Their `src` trees were identical at comparison time. Their older temporary-media, default-PIN and simulated-permission behavior was superseded by the working implementations |

The optional native accessibility service supplies short-lived, unverified dialer-text suggestions. The user must enable it in Android settings and choose to apply a suggestion to editable fields. It never starts capture or modifies stored evidence. Unknown applications, missed/ended calls and generic call-history text cannot create caller suggestions; suggestions expire. It does not retrieve accessibility node trees or grant telephone-line audio access.

Browser permission controls now request/check real browser permissions instead of marking native permissions granted. The encrypted workspace has navigation on small screens and its own PWA scope. Desktop and encrypted-workspace links open separate tabs so switching does not unmount a running capture.

Build commands and the handoff packager now resolve this primary project. Web builds do not replace Compose screens or native assets. The source packager produces one consolidated project and excludes private keys/configuration, recordings, caches, generated builds and local rollback archives. The old placeholder APK generator was removed from the active build; its source remains in the baseline archive, and its placeholder artifact was moved out of the public downloads directory.

## Evidence and identity preservation

- Saved a pre-change source archive, file hashes and Git status before editing. The source archive is private local rollback material and includes the existing signing material; do not publish it.
- Existing user browser profiles, phone data, cloud accounts and recordings were not opened for writes, converted, deleted or resealed. Donor folders were read only.
- Verified unchanged hashes for the original signing key, database/schema implementation, seal implementation, device cipher, media protection, vault access, native cloud configuration/rules and all 14 packaged assets (including all five speech assets). See `protected-source-verification.json`.
- The application ID remains `com.aistudio.eviddex.rkqvwz`, version code 2 / version 1.1. The old and new APKs share signing-certificate SHA-256 `c9a0efcebdb4e75df23a14affc57d5e811f35a3389f5775cd796d82a5ab9f796`.
- Installed the previous verified APK on a new disposable Android 15 emulator and created V1-sealed, V2-sealed and unsealed synthetic fixtures. Updated with `adb install -r`, without uninstall/data clear. The original media bytes/lengths, transcripts, metadata hashes, block numbers and seal hashes passed preservation checks immediately after the update and again after recording/speech acceptance.
- The desktop database remains `VeriVaultDB`; the encrypted browser database remains `eviddex_vault_db`. Neither is renamed or forcibly merged. Existing browser evidence stays bound to its original profile and origin. Native evidence keeps its existing stores and formats.

## Verification

| Check | Result |
| --- | --- |
| Android debug build and test-APK build | Passed |
| Android JVM regression tests | **163 passed**, 23 suites, zero failures/errors/skips |
| Android lint | Zero errors/fatal findings; **95 warnings** retained, including dependency/style notices and existing native-library alignment warnings |
| Both browser TypeScript projects | Passed |
| Web regression tests | **39 passed**, zero failures/skips; additional desktop-sync scenarios also passed |
| Desktop and encrypted-workspace production/PWA builds | Passed; bundle-size warnings remain |
| Native upgrade preservation | V1, V2 and unsealed synthetic evidence passed before/after update checks |
| Installed call-documentation acceptance | Both cases passed: unrelated capture ownership and manual caller/notice/bookmark/Stop/integrity/export |
| Speech cache recovery + actual offline recognition | Damaged only the disposable emulator's cached `base-tokens.txt`; the production loader restored the expected SHA-256. Human MP4 speech fixture passed recognition, estimated speaker separation, seal verification and transcript-tamper detection |
| Speech fixture original Stop | Sealed on the initial Stop after **30,640 ms**, one saved and transcribed chunk, COMPLETE; no retry was needed |
| Browser runtime | Isolated profiles: desktop PIN setup/unlock, workspace navigation, encrypted-vault setup/unlock/relock, permission-dialog state, desktop/mobile rendering and production deep links. Both pages fit a 390px viewport without document overflow |
| APK distribution | Development metadata reports the actual merged APK and SHA-256; production refuses distribution without explicit promotion |
| Whitespace check | `git diff --check` passed |

The browser regression suite includes encrypted chunk reconstruction, actual media-hash checks, ciphertext tampering, aborted legacy migration, exact legacy PIN behavior, retained original seals, failed final transactions, interruption recovery, concurrent/idempotent sealing and stale authorization cancellation. Native cache regressions include same-size corruption, reuse of an intact cache, rejection of bad packaged bytes and retention of the old cache on failure.

Accepted instrumentation logs contain pass statuses and no skipped acceptance cases. The one-test baseline seeding run is setup, not an acceptance count. Installed acceptance covers four distinct cases (preservation, two call cases, speech); preservation was additionally repeated at the end.

## Delivered artifacts

- Current APK: `app/build/outputs/apk/debug/app-debug.apk`, SHA-256 **`4f5a2b433bc653e197bae03294b9e945012bb7da1da274dbac4d369e01e15344`**.
- Previous APK: `docs/consolidation-2026-10-19/baseline-app-debug.apk`, SHA-256 `2db34d75a9f21219fd8bb3bae94e372d7a3f618426f4c98d8cdb7727fade5a66`.
- Private source snapshot: `baseline-source.tar.gz`; baseline inventory: `baseline-sha256.json` and `baseline-git-status.txt`.
- Current identities, changes and checks: `artifact-identities.json`, `baseline-delta.json`, `protected-source-verification.json`, `verification-summary.json`, JUnit XML and accepted logs beside this report.

Android build intermediates were redirected to `/tmp/eviddex-consolidation-build`. When the main disk filled, the previous generated `app/build` directory was retained at `/tmp/eviddex-consolidation-baseline-generated-build`, and the deliverable APK was copied into its normal output location. The previous APK and source rollback archive are retained in this project. Source files and runtime evidence stores were not used for disk cleanup.

## Practical limits

This is a debug-build consolidation with emulator and isolated-browser proof. It does not qualify physical-phone/OEM interruption behavior, both sides of telephone audio, real Google sign-in, live account/cloud lifecycle, provider availability, release signing, Play delivery, 16 KB native-library alignment, sustained recording capacity or production deployment. Existing AI/billing routes remain disabled until configured backend implementations are supplied; simulated success was not promoted into a capability. Cloud transfer/provider acceptance was not repeated against live services during this consolidation. The two browser evidence schemas remain separate; this task does not claim seamless cross-format imports or that all desktop screens are embedded in the native Compose app.
