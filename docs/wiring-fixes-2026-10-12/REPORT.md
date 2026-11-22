# EVIDDEX-App wiring corrections — 2026-10-12

**A1–A5 are corrected, and their scoped verification passed.** The debug build passed 117 JVM tests, all 11 selected Android tests passed, and a separate real Android background-timeout test passed. Fresh progressive and sealed cloud downloads passed the desktop verifier, including tamper rejection. Existing recordings and private backups were not modified. This closes the five findings in the latest wiring audit; it does not certify the whole application for production.

## Scope and preservation

This pass addresses A1–A5 from the [previous wiring audit](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/REPORT.md): final-segment transcription coverage, native video ownership, bounded Stop/finalization, Android foreground-service timeouts and recovery admission feedback. It also corrects the test/reporting gaps that concealed those failures.

The existing database schema, evidence hash/metadata format and desktop verifier remain the compatibility authority. Changes do not migrate, rewrite or reseal existing sealed recordings. Recovery accepts only unsealed evidence and retains its media and previous transcript; replacement speech is committed with a successful seal. No original recording, private backup or existing user cloud account is a test target. Device verification uses the dedicated disposable emulator, not the user's original emulator/device. Final preservation comparison: **all five compatibility-sensitive source files unchanged**; the preserved compatibility files are listed in [preservation-contract-hashes.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/preservation-contract-hashes.json).

The initial device tests exposed further errors during implementation. Those failures are described below and remain distinguishable from the final validation run.

## A1 — Final segment can no longer be skipped at input closure

Previously, the feeder could receive an empty database-query result, then observe that Stop had closed input, and exit even though the final media segment had just been committed. It could mark the attempt COMPLETE and seal an incident with zero processed segments. The audit reproduced one saved segment, zero ASR submissions, COMPLETE and a valid seal.

[ForensicRecorderEngine.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt) now publishes the final saved-segment count through the serialized evidence writer after capture terminates. If an old empty SELECT resumes after input closure, the feeder compares its next index with that immutable count and rereads any remaining segment. Missing or inconsistent rows leave transcription pending.

Completion and sealing independently require the final count, incident total, saved row count, contiguous indexes and processed count to agree. A COMPLETE label alone cannot authorize a new seal. Coverage checks exist before marking speech COMPLETE and again inside the seal transaction.

Deterministic regression cases in [RecordingOwnershipRegressionTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/test/java/com/example/RecordingOwnershipRegressionTest.kt) exercise the original scheduling boundary for both audio and video, plus an independently corrupted processed-count result. Final results: **passed** in the retained 117-test JVM suite and applicable emulator scenarios.

Integrity verification still answers whether retained media, transcript and metadata match their seal. The new capture/seal admission checks establish processing coverage for newly sealed recordings; they do not make recognition infallible or retroactively establish whether an old transcript missed speech.

## A2 — Native resources remain owned through asynchronous release

The previous video fix retained its capture job but left camera/session resources vulnerable when cancellation occurred between callback delivery and coroutine resumption. It also treated a successful camera close call as release evidence, although Android's close acknowledgment is asynchronous.

[VideoChunkRecorder.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt) now owns pending camera/session requests before callbacks arrive. Callbacks register returned resources before coroutine resumption; cancellation requests closure through the owner, including late callbacks. Termination requires release acknowledgment for camera and session, dependent resource cleanup and completion of the callback thread. Cleanup ownership survives cancellation of the capture scope.

Camera configuration failure is handled according to its distinct platform contract: the failed session is already closed, so it must not await an acknowledgment that may never arrive. Rejected requests, late resources, close exceptions and disconnection remain explicit states rather than discarded handles.

[CameraOwnershipTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/test/java/com/example/CameraOwnershipTest.kt) drives the real await adapters with controlled camera callbacks; it covers cancellation before/after delivery and acknowledgment-gated termination. Those are component tests, not physical camera-driver tests. Emulator capture, automatic audio, video decoding and playback provide separate runtime checks. Final results: **passed** in the retained 117-test JVM suite and applicable emulator scenarios.

Platform reference: [CameraDevice.close()](https://developer.android.com/reference/android/hardware/camera2/CameraDevice#close()) and [Kotlin cancellable resource delivery](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/suspend-cancellable-coroutine.html).

## A3 — Stop has bounded responses without abandoning capture or storage

[AudioChunkRecorder.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt) now bounds its shutdown wait and retains the capture job and microphone when shutdown cannot be confirmed. A capture coroutine cancelled before its body begins also releases the already-created microphone.

The engine separately bounds initialization, capture shutdown, final input registration, speech drain and storage/journal waits. Capture shutdown uses a 50-second engine deadline; ordinary speech drain uses 15 seconds; storage/finalization waits use 5 seconds. The instrumentation acceptance bound for an ordinary Stop is 90 seconds, measured before verification reads and hashing.

A deadline is a response boundary. It does not justify dropping a partial WAV, a completed segment registration or an in-flight transaction. If owned work remains unfinished, the engine returns a failure with `shutdownUnresolved`, retains the monitor/owner, blocks another recording and keeps the incident unsealed until cleanup resolves. Dedicated fault tests check that late completed media is preserved and that a new capture cannot overlap unresolved ownership.

A normal Stop can return either:

- **Sealed:** every saved segment was processed, the completed transcript and metadata committed, and the new local seal verifies.
- **Pending:** media remains registered and readable, no completed seal is claimed, and a durable journal explains the need to retry saved speech.

The UI must not present pending as sealed. An explicit retry is a separate user operation and a separate test phase. Tests record the original outcome before reopening an activity or requesting recovery.

A native-ASR failure found during the device run also required correction. Cancellation can return control before native inference has released the shared speech model. Immediate retry previously rejected itself with “Previous speech worker is still stopping.” [ForensicVoiceTranscriber.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicVoiceTranscriber.kt) now waits cancellably for the exclusive model lease. Cancellation never releases another worker's lease and never allocates a second concurrent model instance. [SpeechLeaseRecoveryTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/test/java/com/example/SpeechLeaseRecoveryTest.kt) verifies this ownership boundary; the actual MP4 speech test separately verifies native immediate retry.

Pause is coordinated with seal admission. Before commit admission, replacement text remains staged and a pause preserves the previous visible script. Once sealing has been admitted, the app reports that commit is finishing instead of falsely claiming it paused a transaction. Final A3 results: **passed**, including unfinished capture/storage ownership, late commit, native immediate retry and original Stop outcome checks.

## A4 — Android foreground timeouts stop the service promptly

[ForensicRecorderService.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt) implements Android's data-sync timeout callback. It asks the engine to pause recovery when possible, publishes the correct per-request outcome, removes foreground execution and stops the service promptly. Engine/journal cleanup remains owned outside the service. A pause rejected because sealing is already committing yields a truthful finishing/interrupted receipt rather than a false pause.

Service teardown uses `finally` so an engine or receipt error cannot defer the required platform stop. Unexpected service destruction pauses active recovery without duplicating ordinary capture Stop. A callback from an old timed-out request cannot overwrite a newer request's result.

[RecoveryServiceLifecycleTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/test/java/com/example/RecoveryServiceLifecycleTest.kt) covers callback delivery, errors, stale requests and late commit outcomes. [RecoveryPlatformTimeoutTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/RecoveryPlatformTimeoutTest.kt) additionally asks Android itself to deliver the timeout on a disposable API 35+ emulator with a temporarily shortened budget. It verifies service/notification removal and eventual pending media retention. Final real-platform result: **1 test passed** in 18.275 seconds; Android delivered the timeout, the service/notification ended, and media remained pending. The original absent setting (`null`) was restored by deleting the temporary 1000 ms override.

Platform reference: [Android foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout). This verifies the application response to the callback; it does not simulate six hours of uninterrupted use or every vendor's process-management behavior.

## A5 — Recovery admission and completion are visible

[EvidenceDetailScreen.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt) considers global recording, finalization and unresolved ownership when enabling Retry. Record B displays a reason while record A owns the recorder, instead of offering an action the service silently discards.

[RecoveryRequests.kt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/RecoveryRequests.kt) persists per-record request receipts for requested, running, sealed, rejected, failed, paused and interrupted states. UI intents carry request identity. Service admission errors and foreground-start errors produce visible explanations. Previous-process active receipts become interrupted rather than remaining indefinitely “starting.” Engine finalization events retain their original request and result when storage finishes after the service or callback has ended; old events cannot fail or seal a newer request.

The real UI regression creates pending record B, starts actual audio recording A, checks B's disabled Retry and explanation, stops A, then exercises enabled Retry for B and verifies actual recognition/sealing. Background retry is tested separately. Final A5 runtime results: **both UI retry tests passed**, including global busy feedback and background replay completion.

## Test/reporting corrections and development failures

Earlier passing capture tests called a helper that could reopen the activity and silently retry transcription before checking the seal. They established a final seal, but not the original Stop outcome. The new helper asserts and logs `initial_stop` before any retry; deliberate recovery emits `explicit_retry`. A sealed result requires exact processed coverage. A pending result requires retained media, a pending journal and no block. Logs expose media count, processed count, state and Stop elapsed time. Submission count remains explicitly unavailable rather than being inferred.

The following failures were observed and corrected during this pass:

1. **Native immediate retry:** the MP4 recognition fixture exposed the model-lease rejection described above. This was a real production-path defect, not a reason to add automatic test retries.
2. **Playback route:** a test assumed the original Stop callback's “VIEW IN VAULT” dialog would also appear after service recovery. It now navigates through the actual Vault and captured record, with asynchronous detail/video-state waits.
3. **JUnit signatures:** new expression-bodied instrumentation tests inferred a non-Unit return type. JUnit rejected their classes because test methods must return void. The signatures were corrected; those initialization failures are not counted as feature coverage.
4. **Compose assertions/readiness:** one busy-reason assertion requested a full-text match for a substring. Playback and Retry assertions also ran before asynchronous Room/detail state exposed their nodes. These were harness errors corrected with the intended substring check and explicit rendered-state waits. The latest background-retry failure occurred before a recovery request was sent; it must not be reported as a production retry failure.
5. **Host isolation:** component Robolectric tests no longer start the production SQLCipher Application where native startup is irrelevant. This removes the background native-linkage leakage seen in the earlier audit's combined suite.
6. **Integration compilation:** intermediate builds exposed application-type inference and mismatched receipt-reconciliation interfaces while changes were being integrated. Final validation must use the frozen source set after those corrections.

The initial camera-request test asserted exception object identity; coroutine stack-trace recovery can copy that exception, so it now checks type/message. All intermediate build/device failures remain historical evidence. A later passing run must be reported with its own source/artifact identity, not substituted into the earlier failed log. Existing audit/remediation reports are preserved.

## Cloud and desktop verification boundaries

The configured desktop/native Firebase project remains unchanged. One new disposable test account is used; credentials remain in private temporary/device files and are excluded from the report. Rules, settings, buckets, existing accounts and existing user data are not test mutations.

[LiveProgressiveCloudTest.kt](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/LiveProgressiveCloudTest.kt) exercises the actual app engine and native camera/audio. It requires a SERVER cloud index with `captureState=recording` while capture remains active, downloads the pending manifest and first media object, verifies their SHA-256/byte coverage, then observes original Stop and any deliberate recovery separately. The final cloud package must match its acknowledged hash and retain the segment already saved while recording. Proof paths are unique and retained.

The separate pending-cloud fixture exercises media backup while speech fails, then sealed package publication after injected transcript recovery. Its transcript is injected; it does not establish speech recognition accuracy. Native English/Spanish recognition, overlap and speaker-label behavior are exercised by prerecorded human-speech fixtures.

The emulator microphone is silent/host microphone disabled in the ordinary capture/cloud checks. No live bilingual microphone-injection or physical microphone claim is made. Camera/audio track presence and recorded bytes are checked independently of the prerecorded speech tests. Speaker labels remain acoustic estimates; recognition can omit or misrecognize speech. In the final native two-speaker fixture observed so far, one short tail was rendered as `オーソ` with an unknown speaker despite English source material. Retain that raw output and qualify short-fragment recognition/language attribution. Passing the expected-word and speaker-return assertions does not establish perfect detection of every spoken word or every language fragment.

The desktop check runs the actual unchanged `nativeEvidenceIntegrity.ts` module against fresh Android cloud downloads, verifies pending/sealed media and rejects altered media and sealed transcript. Desktop browser sign-in, UI navigation and playback require separate runtime evidence; a module pass alone does not establish those flows. Final progressive-cloud, pending-cloud and desktop results: **passed**. The actual camera/cloud recording sealed four saved segments after a progressive one-segment cloud receipt while capture was active. Both fresh cloud packages and their pending manifests passed the desktop module; altered media and sealed transcript were rejected.

## Final verification

| Evidence | Final result |
|---|---|
| Debug build and JVM tests | Passed; 117 tests, zero failures/errors/skips |
| Android lint | Zero errors, 90 warnings remain |
| Core API 35 emulator suite | All 11 tests passed; zero skips; 225.379 seconds |
| Real Android background timeout | 1 test passed; temporary setting restored |
| Actual progressive camera/audio cloud save | Observed while recording remained active; downloaded bytes/hash matched |
| Pending-cloud fixture | Media saved despite speech failure; later sealed package verified |
| Desktop verifier | Both fresh packages/pending manifests accepted; transcript/media alterations rejected |
| APK/install identity | Installed and delivered APKs match tested SHA-256 |
| Preservation | Database, encryption, seal, verifier and export contracts unchanged; original data untouched |
| Cleanup | Only the created account, 158 test objects and 37 test documents removed; read-back confirms none remain |

The speech MP4 fixture's original Stop returned **pending after 18.610 seconds**, retaining its one segment with zero completed processing. One explicit retry processed that segment and sealed it. On-screen/background audio and video captures sealed directly in this final run; their observed Stop times were 0.999–2.853 seconds. These timings belong to this emulator/run, not a physical-phone performance guarantee.

The production debug APK is `31ef156dc1edca27c0f5a8634e895617f9a67500c2941c10323b386c7892bf47`; the final test APK is `9a0bdd7961cec3452e7f2e97a0e9e6429ba081893feb35c36c816a82f87adf61`. A test-only Room-readiness correction required rebuilding/linting the instrumentation APK; production APK and unit-tested sources remained unchanged. The final source/configuration inventory contains 124 matching hashes.

A concurrent workspace refresh at 06:51 restored older versions of eight late fix files and some report evidence. The final consistency check caught this before handoff. All 28 changed files were reconciled byte-for-byte with the retained tested patch postimages, the source inventory and 117 raw JUnit results were restored, and the full Gradle check passed again in 22 seconds. Both output APKs remain **byte-identical to the device-tested APKs**. Gradle reused the matching previous unit/build outputs (93 tasks up-to-date, one executed); this is an artifact-consistency check, not a claimed second emulator run. See [source-restoration-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/source-restoration-verification.json).

No recorder service, active camera client or recorder wake lock remained after the checks. The dedicated emulator was stopped and its private cloud credentials removed. Existing devices, AVDs, accounts and private backups were not reset or deleted. Test packages and logs are retained here.

`FLAG_SECURE` masks the app in screenshots: the retained playback image is blank and the recording image shows only the Android notification. Those images are not visual-render proof. Instrumentation verified the actual Vault/player controls, an advancing native playback clock, no playback error, and decodable media with an audio track. Live microphone speech, physical phones/OEM behavior and a fresh desktop browser cloud UI remain unqualified.

See [CHECKS.md](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/CHECKS.md) for commands and retained evidence, and [verification-summary.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/verification-summary.json) for machine-readable results. Earlier failed runs and audit reports remain intact. Other findings from the broader production-readiness audit remain open; no release or deployment was performed.
