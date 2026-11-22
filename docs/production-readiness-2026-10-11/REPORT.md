# EVIDDEX production readiness — October 11, 2026

**Assessment: not ready for public production release.** The native capture, progressive transcription, local seal, and Android-to-desktop backup paths have substantial implementation and emulator evidence. The remaining gaps include demonstrated access-control failures, misleading evidence outputs, release incompatibility, and unproven failure recovery on phones.

Primary scope: `/home/joe/Downloads/EVIDDEX-App`. Secondary scope: the adjacent desktop project and its Android cloud viewer, API, and download endpoint. The old web source also copied inside EVIDDEX-App is not the native runtime. Its divergent rules and deployment files nevertheless create a release hazard.

This was an analysis pass: no application source, recording, account, cloud object, or deployed rule was changed. New checks included installed-app UI navigation, read-only cloud probes, packaged native-library inspection, and source tracing. Existing 53-unit-test / 8-emulator-check results were reviewed, not rerun. Earlier cloud/desktop test results are historical evidence, not proof of a current deployed desktop release. Physical-phone behavior and Play Console state were not tested.

## Launch blockers

### 1. Vault lock can be bypassed — P0, reproduced in the installed app

After tapping **Lock Vault**, the app showed the locked screen. Opening the header Forensic Assistant still displayed the evidence selector and an existing case identifier without a PIN prompt. The assistant reads real incidents directly from Room. Settings also remains accessible and writes a replacement PIN without checking the current PIN. The lock defaults to false on fresh activity state; it is not an application-wide authenticated session.

Evidence: [MainActivity.kt:74](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:74), [assistant route:180](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:180), [AiAnalystScreen.kt:91](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:91), [PIN changes:132](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/settings/SettingsScreen.kt:132). Probe results: [checks.json](checks.json).

Needed: one authentication gate shared by details, assistant, ledger, settings, export, and any future deep links; mandatory first-use PIN setup; authenticated PIN changes; background/session relocking; attempt throttling; connected biometric authentication if offered.

Acceptance: while locked, every evidence-reading or exporting route refuses access; neither navigating to Settings nor restarting bypasses the lock. Verify real and duress paths separately. The audit left the app on Home with the vault session locked.

### 2. Unsafe Firebase rules remain in the Android project — P0 deployment blocker; active exposure not demonstrated

`EVIDDEX-App/firestore.rules` authorizes unauthenticated requests to users, evidence, blocks, billing, transcriptions, and conversations through `isOwner(userId) || !isAuthenticated()`. Standalone transcriptions and test documents are public. The adjacent desktop rules differ and still have a public test path and client-writable billing.

Two fresh unauthenticated GETs to random nonexistent documents in the configured live named database returned **403 PERMISSION_DENIED**. This does not establish public exposure, validate writes, or substitute for a full cross-account rules test. It does establish that the dangerous source file must not be treated as a safe production deployment artifact.

Evidence: [Android rules:18](/home/joe/Downloads/EVIDDEX-App/firestore.rules:18), [desktop rules](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/firestore.rules>).

Needed: one authoritative versioned rules/deployment configuration; deny-by-default permissions; schema/size validation; server-controlled billing; automated anonymous/owner/other-user tests for Firestore and Storage; comparison against the actual deployed rules. App Check can add abuse protection but does not replace authorization. The native app includes App Check dependencies without initializing a production provider for its named Firebase app.

Acceptance: CI rejects the permissive rules; unauthorized reads and writes fail; authorized progressive uploads and desktop downloads pass using the release configuration.

### 3. Fresh installs silently receive fabricated evidence — P0, source confirmed

Every MainActivity startup invokes `DatabaseSeeder.seedIfEmpty`, with no debug-build guard. It creates ordinary-looking traffic-stop and witness records, invented transcript/analysis, files of repeated bytes named `.wav`, and blocks marked verified. These records are not isolated to an explicit demo mode. Some legacy fixtures fail the stricter verifier, as prior reports already acknowledge.

Evidence: [startup:68](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:68), [DatabaseSeeder.kt:25](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/local/DatabaseSeeder.kt:25), [invented record:45](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/local/DatabaseSeeder.kt:45).

Needed: empty production vault; fixtures limited to tests or a clearly separated demo build. Preserve existing user recordings when removing legacy examples.

Acceptance: a clean release install contains zero real evidence until the user records or restores something, and first sign-in does not queue fabricated records for backup.

### 4. PDF output asserts facts it has not established — P0, source confirmed

When no AI summary exists, the PDF inserts claims about a complete recording, civilian conduct, GPS, and continuity. These lines are independent of whether integrity verification passed or location was available. It also labels the output a court-admissible archive. The document has one page, takes only four bookmarks, truncates notes and summary lines, and includes no full transcript. The configurable custodian/jurisdiction fields are temporary Compose state and are not passed into the PDF generator.

Evidence: [fallback conclusions:249](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/pdf/LegalPdfGenerator.kt:249), [bookmark truncation:229](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/pdf/LegalPdfGenerator.kt:229), [single-page generator:30](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/pdf/LegalPdfGenerator.kt:30), [unpersisted settings:77](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/settings/SettingsScreen.kt:77).

Needed: factual report with explicit missing/unverified fields, verification scope, machine-transcript caveats, actual metadata, complete pagination, and no generated legal-admissibility guarantee. Label summaries as summaries and provide the original script and package.

Acceptance: export unsealed, failed-verification, no-GPS, and long bilingual cases. No unsupported conclusions; every requested entry appears without silent clipping; entered custodian metadata persists and exports correctly.

### 5. Evidence confidentiality is not implemented at the application layer — P1 launch blocker for the secure-vault promise

Media uses regular files, transcripts use an ordinary Room database, and PINs are plaintext SharedPreferences with defaults `1234` and `9999`. The Android sandbox and device encryption provide protections, but there is no app-level encrypted vault or authenticated key release. Android backup is enabled with template rules and no evidence/PIN exclusions. Biometric unlock is visibly disabled.

Evidence: [StealthPreferences.kt:14](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/stealth/StealthPreferences.kt:14), [WAV storage:57](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:57), [manifest:32](/home/joe/Downloads/EVIDDEX-App/app/src/main/AndroidManifest.xml:32), [backup rules](/home/joe/Downloads/EVIDDEX-App/app/src/main/res/xml/data_extraction_rules.xml).

Needed: an explicit confidentiality threat model, Keystore-backed encrypted evidence storage and protected PIN verification, deliberate backup exclusions/policy, temporary export cleanup, and key recovery/device-transfer behavior. Decide and disclose whether cloud evidence is provider-readable or end-to-end encrypted.

Acceptance: files/database/backups do not expose plaintext sensitive evidence or PINs outside the authenticated workflow; encrypted capture, recovery, playback, export, and upgrades still work.

### 6. Release binary and download delivery are unfinished — P1, binary/source confirmed

The current native artifact is a 265,322,987-byte debug APK, with no release APK/AAB in build outputs. Release signing is configured but a release candidate has not been produced/validated here. Version code remains 1. The actual desktop download endpoint still serves `eviddex-web-parity-debug.apk`, a different 32,369,630-byte artifact with the same application ID/version, rather than this native build.

More concretely, the bundled sherpa AAR supplies `libonnxruntime4j_jni.so` whose ARM64 and x86_64 ELF LOAD segments have **4096-byte alignment**. APK ZIP alignment passes 16 KB checks, but that does not fix the ELF library. Other inspected 64-bit libraries were aligned to 16384 bytes. See [native-library-alignment.json](native-library-alignment.json).

Evidence: [build configuration](/home/joe/Downloads/EVIDDEX-App/app/build.gradle.kts:15), [desktop download route](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/server.ts:959>), [bundled dependency](/home/joe/Downloads/EVIDDEX-App/app/build.gradle.kts:90).

Needed: rebuild/replace the incompatible native dependency or remove that JNI library if proven unused; test on an actual 16 KB Android environment; produce a signed AAB with controlled upload-key custody, increasing versions, release OAuth certificate registration, and a single verified distribution path. Measure per-device download/install size; the debug APK size alone does not prove the final AAB exceeds a Play limit.

Acceptance: release install/update preserves evidence; English/Spanish models load on ARM64/16 KB devices; Google sign-in succeeds with the release certificate; downloads deliver the reviewed release artifact. [Official Android 16 KB guidance](https://developer.android.com/guide/practices/page-sizes).

## Reliability and evidence-trust work required before launch

### 7. Physical-device and interruption qualification — P1, validation gap plus a recovery gap

Existing regression evidence covers short emulator captures. It does not establish sustained operation on real devices under calls, microphone contention, Bluetooth route changes, screen lock, camera interruptions, battery restrictions, thermal pressure, low storage, process kill, reboot, or revoked permissions.

Completed files are synced before their Room entry is committed. Recovery enumerates database chunks, not orphan files. A crash between the file write and database callback can leave a completed file outside the recovery path. Video also holds an unfinished segment in memory. No low-space preflight/reserve was found.

Evidence: [segment write:73](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/EncodedSegmentWriter.kt:73), [chunk transaction:95](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:95), [recovery:209](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:209).

Needed: durable crash/recovery journal and orphan reconciliation, explicit recording-gap records, low-storage protection, and documented treatment of the last unfinished segment. Test 30–60+ minute sessions on representative low/mid/high-tier devices and supported Android versions. Verify captured speech continuity and A/V synchronization across segment boundaries, not just nonzero file sizes.

### 8. Seal consistency is not independent provenance — P1 for the tamper-proof claim

The implementation checks SHA-256 hashes, chains, bookmarks, transcript metadata, and Merkle roots against a stored local seal. It has no device signing key, independent signed timestamp, externally anchored seal history, or custody-event ledger. Someone able to replace the record and its locally stored hash references can compute a new internally consistent record. Hash collision resistance does not solve that trust problem.

The new activity log reconstructs capture events from the current incident/chunk/bookmark data; it does not log who viewed, exported, recovered, corrected, transferred, or deleted evidence. Its seal entry uses recording duration rather than the actual finalization time.

Evidence: [EvidenceSeal.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/crypto/EvidenceSeal.kt:40), [activity log:24](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceActivityLog.kt:24).

Needed: accurately scoped claims; versioned signed manifests, trusted/publicly verifiable receipts or checkpoints appropriate to the threat model, an append-only custody audit trail, and a verifier usable by an evidence recipient without the original application account. Keep authentication of the original capture distinct from later consistency checks.

Acceptance: independently retained checkpoints detect replacement/rollback; a recipient can verify the package and identify what the result does and does not establish.

### 9. Transcription quality, progress, and provenance — P1

English, Spanish, speaker changes, and overlap have fixture coverage. There is no broad accuracy benchmark for accents, real environments, code-switching, quiet speech, or three-plus people. Existing reports include misrecognized words, a narrowband speaker merge, and a short video fragment labeled Portuguese. The transcriber is language-auto-detect rather than constrained to English/Spanish. It has an unlimited file queue and Stop waits for all pending processing, without a measured-device backlog limit or completion deadline.

Evidence: [transcriber queue:44](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicVoiceTranscriber.kt:44), [language handling:99](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicVoiceTranscriber.kt:99), [Stop wait:239](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:239), [latest proof](../live-transcript-verification/RESULTS.md).

Needed: measured word/speaker accuracy and latency thresholds, visible processing backlog, resumable processing checkpoints, model/configuration provenance in the evidence package, and reviewed transcript corrections stored as new annotations rather than edits to the sealed original. Speaker numbers must remain estimates, not identity claims.

Acceptance: publish measured results for representative English/Spanish recordings; long captures remain responsive and finalize within a defined bound or clearly remain pending/recoverable.

### 10. Cloud lifecycle, restore, and long-recording scale — P1

Progressive upload, resumable sessions, owner binding, immutable Storage objects, and desktop verification exist. The native app has no cloud-vault restore/import flow for a replacement phone. Each revision walks all previous chunks, rehashes them, computes MD5, and fetches metadata, even for objects already uploaded. As segments accumulate this can make per-record work grow approximately quadratically if each revision is processed. Each changed manifest is another immutable cloud object. The sealed ZIP duplicates the media and is also copied locally while staging.

Evidence: [upload loop:128](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:128), [object handling:82](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:82), [ZIP staging:149](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:149), [Storage rules](/home/joe/Downloads/EVIDDEX-App/cloud/storage.rules).

Needed: incremental durable receipts, bounded work/coalescing, last-backed-up media time and lag, practical network/battery controls, safe restore on a new device, storage budgeting, retention and authorized server deletion/garbage collection. Confirm fresh release Android → live cloud → deployed desktop access, offline recovery, account switching, and interrupted large uploads.

Acceptance: a long recording uploads without falling progressively behind or exhausting storage; a replacement phone and desktop can recover and independently verify all acknowledged evidence.

### 11. Sensor and timestamp provenance — P1

Default location is `(0,0)`, initial location may be absent or stale, and `lastLocation` is accepted without a freshness check. Chunk records retain coordinates/motion/orientation but omit fix age, accuracy, provider/mock flags, and sensor availability. Audio bookmark offsets use wall-clock differences while media duration is sample-based, so changing the device clock can misalign them.

Evidence: [TelemetryData.kt:6](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/model/TelemetryData.kt:6), [last location:89](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/telemetry/TelemetryManager.kt:89), [incident snapshot:163](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:163), [bookmark offset:191](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:191).

Needed: explicit unavailable/stale readings, timestamped sensor validity metadata, monotonic capture/marker timing, and separate device wall-clock and trusted receipt times. Avoid treating missing sensors as affirmative telemetry evidence.

Acceptance: denied GPS, stale fixes, absent sensors, and device-clock changes produce accurate warnings and preserved media-relative timing.

## Product, operations, and store release work

### 12. Privacy, account deletion, retention, and disclosure — P1

The app creates accounts and automatically queues evidence uploads once signed in. There is no discovered in-app privacy policy, account-deletion flow, retention policy, or cloud evidence deletion service. Storage rules intentionally deny client deletion; that needs a deliberate server-side lifecycle. Android backup and AI processing require clear disclosures. Do not confuse sign-out with deletion.

Needed: published privacy/data-retention policy, recording/location/cloud/AI disclosures, account deletion in-app plus a working external request route, authenticated deletion workflow with any justified retention explained, and Play Data safety/foreground-service declarations. [Google Play account-deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en).

### 13. AI analysis and desktop service safeguards — P1 if enabled at launch

The native analyst reads `BuildConfig.GEMINI_API_KEY` and calls the provider directly. The current generated debug configuration has no working key, so its local fallback is expected. Adding a real shared secret this way would embed it in the APK. The hardcoded model/provider path and release error behavior are not validated here. The adjacent desktop API exposes AI routes without an authentication/rate-limit middleware in the inspected source. Its subscription endpoint returns a simulated success and fabricated subscription reference; native billing is not implemented.

Evidence: [native analyst:45](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ai/GeminiForensicAnalyst.kt:45), [desktop API](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/server.ts:529>), [simulated subscription](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/server.ts:934>).

Needed: authenticated, quota-controlled provider access without a shared client secret; explicit AI data handling; verified model availability; robust failure behavior; clear separation of machine analysis and original evidence. Either ship without monetization or implement real server-authoritative billing and entitlements before charging users. Review store billing requirements for the intended distribution model before designing it.

### 14. Reproducible release and operational support — P1

No release CI pipeline, release artifact promotion/checksum process, production crash/ANR reporting integration, backend SLO/alerting, or support/incident response procedure was found in the inspected project. A fresh desktop `npm audit --omit=dev` reported four high-severity affected packages along the Firebase → Firestore → `@grpc/grpc-js` dependency chain. Installed `@grpc/grpc-js` is 1.9.16; the high advisory concerns unauthorized certificates returned by `getAuthContext` in certain configurations. This is a dependency finding, not four independently demonstrated application vulnerabilities; server-side reachability and browser bundle exposure need triage. Do not blindly apply the suggested major-version downgrade. No complete dependency/native-library security audit or remote backup-restore drill was completed here. See `npm-audit.json`. Documentation has drift: DESKTOP_PARITY.md still describes some already-implemented features as missing and still refers to superseded recording behavior.

Needed: automated unit/instrumentation/rules tests, release smoke tests, dependency and native-binary checks, protected signing, release notes/migration tests, staging versus production controls, privacy-preserving crash/backup-failure telemetry, cost alerts, support contact, and current runbooks. Diagnostic events must not upload raw evidence/transcripts by default.

Acceptance: a clean checkout produces a traceable release; a staged update preserves existing evidence; failures are actionable without exposing private recordings.

### 15. Accessibility, onboarding, and Spanish UI — P2 before broad distribution

Spanish speech recognition is implemented, but UI copy is largely hardcoded English. Many labels use 10–12 sp text. No TalkBack, large-font, contrast, one-handed emergency-flow, or release onboarding acceptance evidence was found. Users should immediately know whether recording is active, whether input is silent, how much is saved locally/cloud, and what is still processing.

Needed: focused accessibility/device UX testing, localized UI if Spanish-speaking users are a launch audience, clear first-run account/privacy/permission setup, and removal or completion of inert settings. Preserve fast capture when optional location or cloud is unavailable.

## Recommended order and release gate

1. Fix lock/PIN bypasses, unsafe rules/deployment drift, mock seeding, and misleading PDF output.
2. Finish encrypted storage, evidence provenance/custody scope, crash recovery, and sensor validity.
3. Qualify long recordings, speech processing, cloud restore/scale, and all interruption cases on physical phones.
4. Finish privacy/deletion, secure optional AI/billing, release signing/distribution, 16 KB compatibility, and operational support.
5. Run a controlled beta on the signed release build with explicit supported devices and measured quality thresholds; promote only after those gates pass.

The current work demonstrates a functioning core capture pipeline. It does not yet demonstrate a secure, recoverable, independently trustworthy production evidence system.
