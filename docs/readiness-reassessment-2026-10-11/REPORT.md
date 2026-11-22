# EVIDDEX-App production readiness and feature wiring reassessment

Date: October 11, 2026. **Release decision: NO-GO for public production. Suitable for controlled development testing.**

The encryption, PIN boundary, local sealing, bilingual speech pipeline and progressive cloud transport are real implementations. They do not yet constitute a dependable end-to-end evidence product. This pass found additional failure paths and unfinished user flows beyond the previously documented release gates.

## Scope and preservation

Reviewed the native Android `app` module, its tests, manifest, build/CI configuration, Firebase rules, and the adjacent desktop's Android-cloud viewer and optional-service gates. The root React sources inside EVIDDEX-App are not the Compose screens built into this native APK; changes there do not establish native feature completion. This is a product/correctness/readiness audit, not a completed formal Codex Security deep scan or penetration test.

No application-source fixes, installs, app-data resets, user-recording changes, live Firebase writes, account changes, or deployments were performed. Audit documents, build outputs and temporary JVM test fixtures are the only writes. Existing recordings were not opened or altered. Earlier preservation results are historical evidence, not a new device-preservation test.

Evidence labels: **source-confirmed** means an executable path or missing connection was traced; **probe-confirmed** uses isolated JVM data; **risk/unverified** needs a hardware, lifecycle or operational test. A passing test for a deliberately problematic state confirms the finding; it does not mean the defect was fixed.

## Findings that should block release

### R1 — Speech processing can terminate evidence capture (remediated 2026-10-12)

**Update:** Capture is independent of speech throughput; durable, pausable recovery and session-bound callbacks are implemented. Verified by the 72-test JVM suite and the eight-test disposable-device run. See [remediation and qualification limits](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/REPORT.md) and [checks](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/CHECKS.md). The following is the original pre-fix audit evidence.

The speech queue holds 24 completed files. `submitMedia()` throws when it fills or closes. The recorder's chunk callback persists media and then calls this method; the exception propagates into the capture job, which ends recording and invokes Stop & Seal. A missing/broken model or a slower phone therefore affects recording continuity, not just captions. Finalization also refuses a seal when ASR fails or exceeds its 180-second wait.

Five-second chunks mean the queue holds roughly two minutes of pending media; this is not a guarantee of two minutes until failure because processing runs concurrently. The previous bilingual emulator result took substantially longer than the fixture duration, so backpressure is a material qualification issue. Real microphone transcription did not pass the last production-fix run.

Required: keep durable media capture independent of speech throughput, retain a persistent transcription backlog, expose lag and failures, and define how a media seal and later transcript revisions are authenticated without silently rewriting evidence. Test with ASR deliberately stalled for longer than the queue capacity.

Evidence: [speech queue and submission](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicVoiceTranscriber.kt:44), [chunk callback](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:97), [audio error path](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:91), [finalization timeout](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:254).

### R2 — Video stop timeout releases ownership before capture is terminated (remediated 2026-10-12)

**Update:** Timeout retains capture ownership, unresolved shutdown blocks restart, callbacks and notification actions carry session identity, and service/wake-lock ownership follows actual termination. The timeout regression now asserts the corrected behavior. See [remediation evidence](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/CHECKS.md). The following is the original pre-fix audit evidence.

`VideoChunkRecorder.stop()` waits up to 40 seconds for the job, then always sets `job = null`. It does not cancel the still-running job after timeout. A subsequent start passes the `job == null` check and resets the shared stop flag. A stuck driver/write operation that later returns can therefore overlap a new recording. The engine callback resolves the incident ID from current global status, which increases the consequences of a late old-session callback. This audit's isolated timeout probe checks the job lifetime; an actual codec hang remains a device fault-injection test.

Required: hold session ownership until resources and callbacks are terminated; bind every callback to its original incident/generation; refuse restart while shutdown is unresolved. Do not treat a timeout as successful resource cleanup.

Evidence: [video start guard](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:43), [video stop](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:200), [current-ID callback](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:99).

### R3 — Some recoverable media has no reachable recovery control (high; source-confirmed)

**Partial follow-up 2026-10-12:** R1/R2 remediation made manual retry reachable for zero-indexed-chunk records, moved retry into a foreground service, and preserves earlier scripts on failed retries. The remaining R3 qualification has not been closed; its paragraphs below describe the original audit snapshot.


The detail screen only shows **Retry transcription & seal** when database chunks are nonempty. A crash after the first complete file is written but before its database transaction leaves an incident with zero indexed chunks and a valid orphan file. The recovery backend can reconcile that file, but the user cannot invoke it. Startup encrypts orphan media but never runs reconciliation. Export also requires indexed chunks.

Recovery itself starts directly from the screen into an application coroutine. It does not start the recording foreground service or acquire its wake lock. Background/long-running recovery therefore lacks the capture service's execution protection. A failed retry replaces the old unsealed transcript early, before new transcription succeeds, and preserves only selected recovery notes and bookmarks.

Required: discover orphans for zero-chunk records, expose recoverable state, run recovery as a durable protected operation, and preserve earlier transcript/provenance revisions on failed retries.

Evidence: [UI condition and action](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:336), [reconciliation](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/CaptureRecovery.kt:19), [recovery reset](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:208).

### R4 — Cloud restore cannot handle ordinary multi-device/account histories (high; merge conflict probe-confirmed)

Restore downloads every native record in an account, requires all to be sealed, then inserts every device's blocks into one locally numbered ledger. Two phones both start with block 1. The primary key and `REPLACE` insert collide, and the full-ledger verifier rejects the resulting missing coverage. The transaction protects against committing this merge, but the user cannot restore either complete device ledger through the current flow.

One unfinished cloud record blocks restoration of all sealed records. Signing into another account partway through a local ledger can also leave the new account with a chain whose earlier blocks belong to the old account. There is no origin-ledger namespace or per-ledger restore selection. Existing local records prohibit any restore; legacy seals are rejected. No native ZIP import flow was found, despite the storage-error message suggesting restoration from an exported package.

Required: stable origin-device/ledger identifiers, explicit selection and completeness rules, preservation-safe import, and tested replacement-phone/account-switch scenarios. Preserve existing seals and never renumber/reseal history to conceal a conflict.

Evidence: [restore preconditions and commit](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/CloudVaultRestore.kt:24), [block primary key](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/model/LedgerBlock.kt:10), [DAO insert](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/local/EvidenceDao.kt:61), [full-ledger expectations](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/crypto/LedgerVerifier.kt:19).

### R5 — Script export is not qualified through the real document-picker lifecycle (high-risk incomplete wiring)

The TXT picker launcher, pending path and callback belong to `TranscriptScriptCard`. Opening the external picker can call Activity `onStop()`, which locks the vault and removes the entire evidence/recorder subtree. The registered callback and remembered pending export state can disappear before the picker returns. This is a source-traced lifecycle risk, not a newly observed device failure.

The existing export test cannot establish otherwise: it replaces the activity content, intercepts the picker rather than backgrounding through it, and creates its result URI in cache root. The restricted FileProvider now exposes only `legal_reports/` and `evidence_exports/`; that fixture URI fails before the test reaches export. This audit probes that mismatch separately. Unfinished TXT snapshots also live in cache root and are outside the 24-hour startup cleanup, leaving readable abandoned scripts.

Required: own pending exports and result delivery above the authentication subtree, survive background/process recreation, clean abandoned snapshots, and test an actual picker round trip while the vault relocks.

Evidence: [picker state and callback](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/components/TranscriptScriptCard.kt:29), [background lock](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:59), [restricted paths](/home/joe/Downloads/EVIDDEX-App/app/src/main/res/xml/file_paths.xml:2), [stale export test](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/TranscriptExportTest.kt:25), [cache cleanup](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/EviddexApplication.kt:32).

### R6 — Capture, verification and packaging still compete for critical resources (high-risk; source-confirmed coupling, impact unmeasured)

Audio reads stop at every chunk while the same coroutine syncs the file, encrypts it, hashes it and awaits the database write. The microphone remains active with a finite native buffer. A slow disk/encryption/database operation can overrun that buffer. Full-ledger verification and sealed-cloud verification hash all media inside Room transactions, blocking other writes, including an active capture's chunk registration. No measured sample-continuity or worst-case latency test establishes that this is safe.

Sealed cloud upload also creates a readable ZIP, copies it into spool, encrypts that copy, and later decrypts a full upload temporary file. Storage planning only reserves 128 MiB for capture and does not reserve space for these package copies. Long captures can be locally sealed but fail backup repeatedly when disk space runs out. Desktop download retains all media blobs and hashes a full package ArrayBuffer; long-recording memory limits are unqualified.

The backup worker is an ordinary constrained WorkManager job, without expedited scheduling or long-running foreground promotion. It therefore does not guarantee an immediate remote copy, and long packaging/upload work needs interruption/quota qualification. Resumable upload receipts help, but do not establish a measured maximum backup delay. [Android task scheduling](https://developer.android.com/develop/background-work/background-tasks/persistent), [long-running workers](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running).

Required: continuous capture draining independent of expensive work, short database snapshots with verification outside write transactions, space-aware streaming packaging, and hours-long video tests during verification, upload, low storage and network interruption.

Evidence: [audio read/callback sequence](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:64), [ledger transaction](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/ledger/LedgerScreen.kt:135), [cloud verify and package construction](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:122), [upload temporary copy](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/security/EvidenceFiles.kt:62), [desktop package allocation](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeCloudEvidence.ts:60>).

### R7 — Desktop access to Android evidence bypasses the desktop vault-lock state (high; source-confirmed)

The adjacent desktop app renders `NativeCloudVault` in its non-subscriber vault branch without checking `isVaultLocked`. That component checks Firebase account identity but accepts no vault-lock/session input. A signed-in user's Android cloud records can therefore remain accessible through this path despite the desktop vault being marked locked. Independently, desktop initialization forcibly resets the PIN to `1111`, and the calculator accepts both `1111` and `2026` in addition to the configured PIN. These are current source findings, not claims about an unauthenticated cross-account Firebase read.

Native PIN fixes do not remediate desktop access. Downloaded Android records are also stored as readable IndexedDB manifests/media blobs, so native SQLCipher/Keystore protection does not extend to desktop copies. Required: apply an actual shared desktop authentication/session boundary to every cloud and cached-evidence entry point, remove fixed alternate PINs, and test locked, expired, signed-out and account-switch states. This audit did not operate the user's browser session.

Evidence: [unconditional cloud panel branch](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx:652>), [forced desktop PIN](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx:267>), [alternate calculator PINs](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/components/CalculatorOverlay.tsx:64>), [cloud component boundary](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/components/NativeCloudVault.tsx:7>), [desktop cache](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeCloudEvidence.ts:21>).

## Other incomplete feature wiring

| Area | Actual current behavior | Remaining work |
|---|---|---|
| Live cloud status | WorkManager queues completed segments; detailed status appears in a vault record. Receipt time and backed-up media duration are written but never read by UI. Recorder has no cloud status component. | Show account, queued/acknowledged media, lag, offline/retry/blocked state while recording. Do not imply instantaneous remote durability. |
| Account ownership | Uploads bind each incident to the first cloud account. Sign-out retains all local records; later accounts cannot upload earlier bound records. | Explain the distinction between device vault and cloud account, show original owner, and support a deliberate preservation-safe transfer policy if desired. |
| AI analyst | Question text is ignored by the implementation; every question returns the stored record. All analysis types produce the same factual summary with a different heading. | Clearly label as a record summary or implement authenticated, quota-controlled analysis and tested answers. Billing and desktop AI/transcription/report endpoints are intentionally 503-disabled. |
| Assistant freshness | Selected incident/chunks/bookmarks are snapshots populated only on initial selection; incoming transcript/record updates do not refresh an existing selection. | Observe the selected record and distinguish saved results from current evidence. |
| Evidence log | Searchable timeline of speech, bookmarks, media and media end. | No durable custody events for exports, viewers, verification outcomes, cloud acknowledgments, recovery attempts or transfers. Hashing local content is not independent capture-time or identity attestation. |
| Sensors | A location request starts asynchronously; initial incident coordinates can be 0,0. Chunk metadata has sparse sensor snapshots, plus availability notes in the script. | Detail header must honor unavailable location; graph currently calls one value per chunk “Continuous 3-axis” telemetry. Either record a real sensor time series or label the sampled scope. |
| Privacy/support | Support and deletion open drafts to **ecoregreso@gmail.com**; no email is sent by this audit. | Public privacy/deletion page, operated identity-verification/deletion process, retention and cloud-object cleanup. Automatic deletion is not implemented. |
| Settings/header | Settings says “Encryption: Not yet implemented”; menu says “CLOUD SYNC UNAVAILABLE.” | Replace stale constants with accurate implementation/account state. These contradict the functioning encryption/backup paths. |
| Local lifecycle | Export works through packages/PDF; native import and selective local storage reclamation are absent. | Add a safe retention/export/restore strategy before users fill storage; do not casually delete ledger entries or recordings. |
| PDF errors | PDF generation/sharing coroutine has no error handler at its call site. | Handle full disk, unreadable storage and missing share handlers without an uncaught app exception. |
| Spanish and accessibility | English/Spanish ASR exists; almost all UI text is hardcoded English and many labels use 9–12sp. | Resource localization, TalkBack, large text, contrast, touch-target and emergency-flow acceptance. Spanish speech support is not a Spanish interface. |

Additional references: [unused backup receipts](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:198), [disabled analyst](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ai/GeminiForensicAnalyst.kt:24), [assistant snapshots](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:105), [log scope](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceActivityLog.kt:24), [stale settings](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/settings/SettingsScreen.kt:292), [stale header](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/components/AppChrome.kt:73), [PDF call](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:265).

## Security, release and operations gates

- **Current artifact is debug v1.1/code 2.** No release AAB/APK was found. Release signing configuration expects an externally controlled key. Moving from a debug-signed installation to a differently signed public release needs an explicit data-preserving migration plan; do not uninstall the existing app to solve an update-signature conflict.
- **App Check is not wired.** Dependencies include debug/reCAPTCHA providers but no initialization/provider installation was found for the named `EvidenceBackup` Firebase app. Owner-only rules provide authorization, not app attestation or resource quotas. Storage rules permit unbounded-size owner-created objects, and self-service account creation plus missing quota controls leaves an operational abuse/cost boundary unfinished. Live console enforcement and quotas were not inspected in this pass. [Firebase Android setup](https://firebase.google.com/docs/app-check/android/play-integrity-provider).
- **Independent provenance remains absent.** Version-2 hashes bind retained data and reject inconsistent changes. They do not prevent an actor with write control from replacing data and recomputing the entire chain. Cloud evidence index documents remain owner-updatable; immutable Storage objects alone do not supply an independently trusted checkpoint. Keep claims scoped to consistency, or implement signing, external receipts and custody-event verification.
- **Store/privacy operations are unfinished.** Google permits a support email as part of an external deletion resource; an automatic deletion API is not inherently required. An accessible published deletion resource and a functioning fulfillment process are still needed for apps with account creation. [Google Play requirements](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en).
- **Device/runtime qualification is missing.** Actual 16 KiB page-size execution, enrolled biometrics, OEM background restrictions, interrupted calls/routes, rotation, permission changes, thermal/battery pressure and sustained low/mid/high-tier phone capture remain unverified. Native binary alignment is necessary but insufficient. [Android page-size testing](https://developer.android.com/guide/practices/page-sizes).
- **Monitoring and operations are partial.** No crash/ANR integration or end-user backup-failure reporting path was found. Alerting, retention/garbage collection, cost limits, restore drills and support runbooks need operational proof; source configuration cannot establish a staffed process.
- **CI coverage is incomplete.** The workflow runs a selected emulator subset but omits video, recovery, preservation, real picker, cloud restore and live cross-device tests. Rules job tests Firestore only. README says JDK 21, while daemon criteria explicitly request JDK 25; document/verify clean-machine provisioning. Remote CI execution has not been established. Dependency lint warnings are not, by themselves, proof of vulnerabilities.

## Verification in this reassessment

Results and isolated probe output are recorded in [CHECKS.md](/home/joe/Downloads/EVIDDEX-App/docs/readiness-reassessment-2026-10-11/CHECKS.md). The existing **60 JVM tests passed on an explicit rerun**. **Three additional audit probes reproduced** the video timeout's surviving job, the two-device ledger merge conflict and the export test's invalid provider path. Lint completed with **0 errors and 88 warnings**. These probes assert problematic current behavior, not a repair. The first sandboxed Gradle attempt could not create its cache lock; the same offline checks were then run with approved access to the existing Gradle cache. No device installation or destructive instrumentation was used.

The retained APK matches the prior artifact: SHA-256 `945cab23600c92acf898c20f2de45da534d1e66a1399d5b191087d4716b7c7ff`, 285,754,021 bytes. It contains 36 native libraries across four ABIs; the excluded `libonnxruntime4j_jni.so` is absent. Earlier evidence inspected all 18 64-bit ELF libraries. Lint still warns about the excluded library in the source AAR; that warning alone does not mean it is packaged.

Previously retained emulator/cloud evidence was reviewed, including successful storage preservation, Stop & Seal, tamper checks, bilingual prerecorded fixtures, desktop playback and empty-vault restore. Those successes cover their tested scenarios. The prior live-microphone attempt captured silence and did not verify actual microphone transcription. No fresh physical-phone, live-cloud, desktop-browser or app-store run was performed here.

## Recommended order and acceptance criteria

1. Fix R7 alongside R1–R3: protect desktop access to Android cloud evidence; establish uninterrupted durable capture, conclusive stop ownership and reachable protected recovery. Require fault-injection tests plus long real-phone capture with a stalled transcriber and concurrent verification.
2. Fix R4–R5: restore independent device ledgers without replacing originals; verify the actual external picker, relock and return. Test two phones, a replaced phone, one unfinished record, an account change and an existing local vault.
3. Address R6 and cloud observability: bound storage/memory use; surface cloud lag; show that recording survives offline and low-space transitions. Verify large recordings on desktop and compare downloaded bytes and scripts.
4. Reconcile visible features/claims, disable unfinished capabilities explicitly, and complete privacy/support and release operations.
5. Promote only the exact signed release that passes preservation upgrade/restore, device/16 KiB, accessibility, language accuracy and latency gates. Preserve existing recordings and private backups throughout.
