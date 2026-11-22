# EVIDDEX additional wiring audit October 13 2026

**EVIDDEX still has important capture, recovery, export and access-control gaps.** This audit identifies 12 finding groups in the current native Android app and the desktop path used to access its cloud evidence. Six isolated checks reproduce undesirable behavior in the production engine, recorder, service, parser or verifier. The 140 existing unit tests remain green; their success does not cover these additional failure paths.

The most urgent work is to protect desktop cloud evidence when the vault is locked, detect a microphone that delivers no samples, make retained interrupted audio accessible, separate capture reads from slow storage work, and support cloud histories spanning more than one device. Existing Stop coverage, camera ownership and retry-feedback repairs remain present. Several broader findings from the October 11 audit were outside those repairs and remain open.

This is a correctness and wiring audit. It is not a completed penetration test or physical-phone qualification. Application sources, models, configuration, signing key and the delivered APKs were not changed. Existing recordings, installed devices and live cloud accounts were not accessed or modified. Evidence and reproduction sources are saved in this report directory.

## Findings requiring priority fixes

### F01 High Desktop cloud evidence bypasses the vault lock

The desktop's non-subscriber Vault branch renders `NativeCloudVault` without checking `isVaultLocked`. The cloud component checks the Firebase user but receives no vault-unlock state or session. A signed-in user's Android evidence can therefore be opened, played and downloaded through this branch while the desktop vault is marked locked. This concerns access within an already signed-in browser; it does not establish a cross-account Firebase authorization failure.

The same desktop startup path overwrites a configured PIN with `1111`, and the calculator accepts both `1111` and `2026` in addition to the configured PIN. Those behaviors remain in the current files. They are separate weaknesses in the same desktop access boundary, previously identified as R7.

Sources: [desktop vault rendering](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx:654>), [PIN reset](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx:270>), [calculator fallback PINs](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/components/CalculatorOverlay.tsx:67>), [cloud component](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/components/NativeCloudVault.tsx:35>).

Required fix: preserve the configured PIN, remove fallback unlock codes, and bind cloud listing, opening, playback, cache access and download completion to a real desktop vault session. Relocking must stop playback and prevent late asynchronous results from reopening evidence. Verify the complete signed-in, locked and relocked browser workflow.

### F02 High Recording can remain active without receiving microphone samples

The audio read loop treats every zero-sample read as a short wait and retries indefinitely. There is no elapsed-time deadline or sample-delivery state. `captureReady` only means microphone initialization/start returned successfully. The low-input warning depends on the last measured amplitude, whose initial value is `-60 dB`; when no samples arrive, that value never changes and does not meet the `< -65 dB` warning condition.

The production `AudioChunkRecorder` and engine were exercised with a Robolectric audio source that always returns zero samples. After advancing Android's elapsed clock by 60 seconds, the engine still reported recording and capture-ready, with zero saved chunks, no error, and a false low-input-warning condition. This is controlled component evidence, not a physical microphone run. It distinguishes a source delivering no samples from actual recorded silence, which does update the audio level.

Sources: [zero-sample loop](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:91), [capture-ready publication](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:267), [initial amplitude](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/model/TelemetryData.kt:22), [call warning](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/call/CallRecorderScreen.kt:138), [ordinary warning](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/recorder/RecorderScreen.kt:108).

Required fix: track the last received sample time and audio-source silencing/routing state. Show an explicit no-input state and a bounded failure response while preserving completed media. Test no samples, recorded silence, route loss, recovery of input and user Stop separately.

### F03 High Retained interrupted WAV audio remains inaccessible

The audio recorder writes a zero-filled 44-byte header and repairs it only when a segment finishes. A process interruption before that repair can leave real PCM bytes after an invalid header. Recovery rejects the file as the last incomplete segment, retains it outside the registered chunk table and then refuses transcription if no completed chunks exist. Playback, normal export and cloud backup operate on registered chunks, so the retained original is not available through those paths.

A fresh probe created a disposable file matching this interrupted-writer layout: 44 zero header bytes followed by one second of PCM. Production recovery retained all **88,244 bytes unchanged**, indexed zero chunks and reported `No completed media segments are available for recovery.` The probe establishes the recovery response to that layout; it did not kill a physical recording process.

Sources: [header creation and repair](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:88), [incomplete-segment exclusion](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/CaptureRecovery.kt:31), [WAV validation](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/CaptureRecovery.kt:52), [recovery rejection](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:302).

Required fix: expose retained incomplete artifacts for inspection/export and add a conservative salvage path for supported WAV layouts. Preserve the exact original and create a separately identified derivative with documented assumptions; never silently repair, overwrite or certify the original as complete. This remains part of the older R3 recovery qualification.

### F04 High Slow storage work can block capture reads

Audio capture awaits `onChunkReady` before reading the next segment. That callback encrypts the file and waits for a shared writer transaction that hashes and registers it. Speech writes, bookmark writes, verification and other database transactions can contend with that registration. Video's output consumer also waits for segment validation and registration before continuing to drain its finite channel.

This coupling is confirmed in source. The bookmark probe below demonstrates a queued writer operation waiting through a storage delay, but no physical-phone audio loss or loss duration was measured in this audit. Android documents that the audio buffer can overrun when the application does not read it frequently enough. [Android AudioRecord contract](https://developer.android.com/reference/android/media/AudioRecord)

Sources: [audio callback wait](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:110), [protection and writer wait](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:127), [ledger verification transaction](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/ledger/LedgerScreen.kt:135), [video consumer](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:121), [video segment callback](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/EncodedSegmentWriter.kt:74).

Required fix: keep sample acquisition and codec draining separate from encryption, hashing, database registration and packaging through a durable, bounded handoff. Detect and document any actual capture gap instead of allowing the transcript/timeline to imply uninterrupted audio. Qualify sustained capture with slow storage, concurrent verification, cloud work and a stalled transcriber. This is the remaining R6 risk, not a regression in the repaired ASR queue.

### F05 High Cloud restore rejects common account histories

Restore requires an empty local vault and requires every native cloud document to be sealed. A single unfinished record blocks the entire restore. It also inserts all account records into one local ledger, although independent devices can each produce a valid block numbered 1. There is no device/ledger identity or separate-ledger restore selection.

The fresh probe sealed one incident in each of two independent production engines, parsed both manifests through production `CloudVaultRestore.parse`, and applied the production restore insertion/verification transaction to a disposable empty database. Both seals were individually valid. The combined restore failed with `Sealed incident has no ledger block` after the second block-number collision, and the transaction correctly rolled back. No existing vault was replaced. This reproduces the older R4 limitation against the current code.

Sources: [empty-vault and all-sealed restrictions](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/CloudVaultRestore.kt:24), [single-ledger insertion and verification](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/CloudVaultRestore.kt:54), [block replacement policy](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/data/local/EvidenceDao.kt:74).

Required fix: retain independent original ledger identities and seals, support selected/separate restores, and preserve unfinished evidence independently. Adding cloud evidence to an existing vault must not rewrite that vault's history. Test two devices, replacement-device histories, pending records and nonempty local vaults.

## Further confirmed bugs and incomplete connections

### F06 Medium Ordinary recording startup can fail without a visible result

Call capture supplies a request ID and receives a failure receipt. Ordinary Recorder and Home quick capture do not supply one. If Android refuses foreground admission before the engine starts, the service catches the error but publishes neither a receipt nor a recorder error for those ordinary requests. The new service probe injected that refusal: zero capture calls, no error and zero receipts, with the service stopped.

Permission denial in the ordinary Recorder also returns without an explanatory error. Separately, the Call screen disables Stop while `captureReady` is false and has no preparation-cancellation action, so a blocked initialization can leave its user waiting without an in-screen way to cancel.

Sources: [ordinary start intent](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/recorder/RecorderScreen.kt:125), [permission result](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/recorder/RecorderScreen.kt:137), [service failure branch](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:128), [call preparation controls](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/call/CallRecorderScreen.kt:324).

Required fix: use exact capture-request feedback for every recording entry point, distinguish preparing from receiving audio, explain denied permissions, and allow safe cancellation of a preparing request without losing its incident or permitting a late start.

### F07 Medium Audio bookmarks can point to the wrong moment

`markBookmark` snapshots the wall-clock timestamp when called but calculates the AUDIO playback offset when the queued database operation executes. Writer delay therefore shifts the bookmark later. The two values can describe different moments, and the incorrect offset becomes part of a valid seal.

The production-engine probe gated a writer operation, submitted a user bookmark and advanced Android's elapsed clock by ten seconds before releasing the writer. The saved tap timestamp was 19 ms after initiation; the saved playback offset was 10,000 ms, a **9,981 ms discrepancy**. The resulting incident sealed successfully. These values are from the final controlled-clock run.

Source: [bookmark creation](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:275).

Required fix: snapshot the intended playback position with the user's action and carry it into the write. Account for documented capture gaps, use the recorded-media timeline consistently, and preserve a regression with a delayed writer.

### F08 Medium Stopping a local notice can omit its terminal evidence event

The service logs `LOCAL_NOTICE_INTERRUPTED` from the cancelled notice coroutine. The engine rejects bookmarks once finalization has begun. If Stop begins finalization before that cancellation callback executes, the interruption event is silently discarded. The saved log can contain requested/started with neither ended nor interrupted.

The probe exercised the production engine call made by that cancellation handler after Stop admission. The incident sealed with only `LOCAL_NOTICE_REQUESTED` and `LOCAL_NOTICE_GENERATION_STARTED`. Its local integrity check passed, showing that consistent hashes do not establish a complete event log. This is not a physical tone or remote-audibility test.

Sources: [notice cancellation and Stop](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:180), [interrupted-event handler](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:249), [finalizing bookmark rejection](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:278).

Required fix: give internally generated terminal events an exact-session append path and drain notice cancellation before seal admission. Continue rejecting stale user actions and events from another recording.

The existing notice Stop test checked that playback was released and no ended event appeared. Its fake `stopAndSeal` only increments a counter, and its fake bookmark method does not apply the production finalization guard. I missed that difference when accepting the call integration. The test did not establish that an interruption event persisted in sealed evidence.

### F09 Medium Script saving is tied to a screen removed on external activity exit

The text export callback, export-path state and coroutine scope belong to `TranscriptScriptCard`. `MainActivity.onStop` locks the vault, causing the shell to remove the authenticated screens containing that card. Launching an external document picker therefore has a lifecycle path that disposes the component owning the export result. No activity-owned operation or pending-export journal completes the handoff after relock/re-entry.

This is source-confirmed lifecycle wiring, with physical document-picker acceptance still open. The earlier picker test intercepted the launch and did not qualify this complete exit/lock/return path. Android requires activity-result callbacks to remain available across recreation. [Android activity-result guidance](https://developer.android.com/training/basics/intents/result)

An abandoned script snapshot is written as readable text directly in cache root. Startup expiry cleans `legal_reports` and `evidence_exports`, not these `transcript-*.txt` files. Thus this path also falls outside the disclosed 24-hour export cleanup.

Sources: [export state and callback](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/components/TranscriptScriptCard.kt:30), [snapshot location](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/components/TranscriptScriptCard.kt:78), [relock on Stop](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:61), [authenticated-screen removal](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/MainActivity.kt:138), [cache expiry](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/EviddexApplication.kt:41).

Required fix: retain a protected export operation independently of the card, keep its result registration available, and require the appropriate session before releasing evidence. Put temporary scripts under an explicit cleanup policy. Test save, cancellation, relock, rotation, process recreation and re-entry through the actual document provider.

### F10 Medium Integrity failures do not reach the Vault review filter

The detail screen stores an integrity failure only in local Compose state. The Vault's alert styling and Needs review filter rely on `Incident.isTampered`, but no production verification path sets that field or provides the list with an equivalent result receipt. A sealed record that just failed verification can therefore return to the Vault as a green SEALED record and remain absent from Needs review.

Sources: [verification result assignment](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:344), [review filter](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/VaultScreen.kt:101), [card alert condition](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/VaultScreen.kt:212).

Required fix: publish a verification receipt tied to the exact incident/seal and reflect it in list filters and detail status. Preserve the sealed payload. Unsealed/pending evidence is a valid incomplete state and must not be marked tampered merely because it has no seal.

### F11 Medium Assistant context can be stale or mixed after selection changes

The assistant stores a complete incident snapshot and loads chunks/bookmarks once. Its incident-flow effect only selects a record when no selection exists; later transcript, segment or seal updates do not refresh the selected snapshot. It can therefore summarize an earlier version of the active evidence.

Selection changes launch separate chunk/bookmark loads without cancellation or a selection-generation check. A slower previous selection can overwrite the data for a newer selection, creating a context with one incident's header and another incident's media/bookmarks. These are source-confirmed data-flow gaps; no physical UI race was reproduced.

Sources: [selection state and initial loading](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:91), [one-time flow effect](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:105), [uncorrelated selection loads](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:191).

Required fix: select by incident ID, observe the matching current incident/chunk/bookmark flows, cancel obsolete loads and bind each generated output to the snapshot it actually used.

### F12 Low Settings contradicts the actual encryption implementation

Settings still says `Encryption: Not yet implemented`. The app already uses SQLCipher for the database and device-bound AES-GCM for media, and the Privacy panel describes that implementation. These contradictory disclosures make it difficult to understand which data is protected.

Sources: [stale disclosure](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/settings/SettingsScreen.kt:292), [database encryption](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/security/EncryptedDatabase.kt:11), [media encryption](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/security/EvidenceFiles.kt:33), [privacy disclosure](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/settings/PrivacyPanel.kt:27).

Required fix: reconcile the wording and distinguish protected local storage, readable exports and provider-readable cloud copies. A disclosure change does not substitute for encryption/device qualification.

## Features that remain incomplete

- The Call screen documents microphone/speakerphone capture. It has no real call transport, default-dialer registration or internal telephone audio capture. Those capabilities have not been implemented and are explicitly excluded by its current wording.
- There is no incoming Android audio Share target or arbitrary recording import. Cloud restore is not file import. Export, upload and restore still map all AUDIO evidence to WAV; importing M4A/MP3 requires preserving original format/MIME throughout those paths and desktop playback.
- Cloud AI is disabled. Assistant buttons return stored facts, and custom questions are not answered by an AI service. That is intentional and disclosed, but it remains an unfinished capability.
- Account deletion opens a support email draft. It does not create a tracked deletion operation or perform deletion. A functioning fulfillment workflow and published deletion resource require separate operational verification.
- App Check dependencies are present, but no provider installation was found for the named Firebase backup app. CI covers only a selected device subset and Firestore rules; it omits video, call, document-picker and restore acceptance. These are deployment/verification gaps rather than evidence of a currently bypassed Firebase owner rule.
- The native deliverable remains a debug APK. Signed release/upgrade preservation, physical microphone and camera behavior, enrolled biometrics, sustained capture, actual phone routes and OEM background policies remain separate acceptance gates.

## Verification and preservation

The fresh baseline run passed **140 tests in 19 suites**, with zero failures/errors/skips. Lint reported **0 errors, 0 fatal issues and 60 warnings**. A separate final run passed **six diagnostic probes**, with zero failures/errors/skips. Here, a passing diagnostic means its assertions reproduced the defect; it does not mean the app was repaired. Results and command logs are retained in [verification-summary.json](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/verification-summary.json), [reproductions.txt](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/reproductions.txt), [baseline log](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/jvm-lint.log) and [final diagnostic log](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/probes-final.log).

The first temporary Gradle configuration added the probes to the Java source directory rather than the built-in Kotlin source directory, so that first successful run contained only the 140 baseline tests. The missing diagnostic suite was detected by inspecting JUnit XML, the temporary source registration was corrected, and the probe suite was run separately. Five initial probes passed; adding the no-samples recorder probe produced the final six-probe run. No baseline and diagnostic runs are presented as one combined test execution.

All **210 frozen source, configuration, asset and APK files** remain byte-identical. The existing app APK still hashes to `bfb99e20e5b31dec4aaabb7a3ee1b7a2fed490816ac8f0872eb8166ec9f8fa87`. The instrumentation APK still hashes to `2f8bbff88a15b8d338a4b0a1e5b0bcc040861b4c4fcbfce69707d050578a0c94`. The [before](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/before-hashes.json) and [after](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/after-hashes.json) inventories establish source/artifact preservation for this audit, not the contents of an uninspected physical phone.

The engine probes use real temporary Room databases with controlled capture/speech faults; the no-samples probe uses the production audio recorder and a Robolectric audio source. No new emulator, physical-phone, live cloud or browser acceptance run was performed. Earlier successful cloud and media tests remain scoped to their recorded scenarios. Live microphone transcription is still unverified on the host whose audio driver previously delivered near-silence.

See [CHECKS.md](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/CHECKS.md) for reproduction commands and boundaries. Fix desktop access and capture/recovery first, then restore, timeline/notice consistency, export lifecycle and the remaining UI/feature connections. None of these fixes should rewrite existing sealed recordings.
