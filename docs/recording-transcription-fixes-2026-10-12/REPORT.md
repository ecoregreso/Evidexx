# EVIDDEX-App — capture / transcription and shutdown remediation

Scope: findings R1 and R2 in the 2026-10-11 readiness reassessment, plus the service, recovery, cloud-status and UI wiring required by those fixes. This is not an overall production certification.

## What changed

**R1: speech processing no longer controls capture.** The former 24-file `trySend` queue could throw directly into the audio/video capture callback. Capture now protects the completed file and commits its chunk/hash/metadata transaction before issuing a coalesced wake-up. A separate worker reads committed segments from Room in index order. Speech initialization, inference, submission failures and timeouts are isolated from capture and from scheduling completed media for backup.

The in-memory speech handoff is rendezvous-based, with one file in flight; pending files remain represented by durable chunk records. Recognized lines wait for durable journal writes instead of accumulating unlimited callback work. A single native model lease prevents concurrent abandoned recognizers from multiplying memory usage. A worker still returning from native inference cannot publish into a later recording.

Room version 3 adds an encrypted transcription-attempt journal. Migration adds only this journal and its index; existing evidence and ledger rows are not rewritten. Attempts retain the previous script and their staged speech. Recovery replays saved media from segment zero to reconstruct timestamps and acoustic speaker context. It publishes a replacement script only after the replay succeeds, preserving previous attempts locally and avoiding duplicated lines across attempts. A failed or paused retry leaves the previous incident script intact.

**Stop and recovery have different budgets.** Live Stop initiates media shutdown first, then allows up to 15 seconds for speech completion. An unfinished transcript leaves the recording unsealed and explicitly pending in the Vault. Recovery has a 180-second deadline for each segment and for trailing speech, rather than one deadline for the whole backlog. A progressing backlog can finish; the recorder, evidence screen and notification offer Pause transcription. Pausing retains saved media and staged work for another retry. Each retry reconstructs speech context from the beginning; it does not resume an inference checkpoint.

**R2: video owns its resources until termination is established.** Video Stop shares a serialized shutdown result. It allows 40 seconds for normal completion, requests cancellation, and allows another 5 seconds for cleanup. It retains the job reference throughout. Availability requires the job to finish, native resource release to succeed, and the camera handler thread to terminate. If that cannot be established, the engine reports unresolved shutdown and rejects another capture. The foreground service/notification and wake lock remain owned until cleanup completes; the screen no longer forcibly stops the service on an error callback.

Every recording receives a fresh capture/transcriber session. Media, speech, telemetry, progress and failure callbacks carry that session identity. Old callbacks cannot select a newer incident from global state. Completed-file registration finishes even if its capture coroutine is being cancelled. Repeated Stop calls share one finalization and produce at most one seal. Duplicate Start requests are also refused at the service, so they cannot replace an active video's foreground camera type. Notification Stop intents carry the original incident identity.

**Recovery wiring:** the Vault starts a foreground data-processing service before beginning replay. Retry is reachable even for an unsealed record whose completed files have not yet been indexed; the existing reconciliation code checks those files. Backlog/progress, speech errors, completed transcription, pending sealing and unresolved shutdown are distinguished in the UI. Cloud records remain unsealed while recovery is in progress. The cloud manifest and seal formats remain unchanged.

## Verification

**Passed:** 72 JVM tests, eight disposable-device tests, Android lint with zero errors (90 warnings), and both debug builds. Live cloud backup/recovery and the unchanged desktop verifier also passed; the disposable cloud account and its test objects were removed.

Final results are recorded in [CHECKS.md](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/CHECKS.md), with retained logs, JUnit results, source hashes and APK hashes beside this report.

Regression coverage includes:

- 40 captured segments while ASR is stalled, exceeding the former 24-file queue capacity; capture, durable storage and cloud scheduling continue.
- Speech initialization/processing failure, bounded Stop with backlog, retained failed scripts, and replay after closing/reopening the database and constructing a fresh engine.
- A progressing replay lasting longer than one segment deadline, plus pause/retry without changing original evidence.
- Cancelled capture callbacks finishing completed-file registration.
- A non-cooperative video job surviving its shutdown deadline: its handle remains owned, restart is refused, and ownership becomes available only after completion.
- Delayed old-session media/speech callbacks; repeated Stop; consecutive audio/video sessions; bilingual speaker-labelled text; transcript/media tamper rejection.
- Version 1 and version 2 database migration compatibility and refusal to rewrite existing seals.

The historical timeout probe in the original audit directory now asserts the corrected behavior. The ordinary regression is `VideoShutdownTest`; the audit's unrelated probes retain their historical purpose.

## Preservation and qualification limits

The existing installation on emulator-5554 was not upgraded, uninstalled, cleared, force-stopped or used for mutation tests. Existing private backups under `/home/joe/EVIDDEX-private-backups/before-production-fixes-2026-10-11/` were retained. A fresh read-only device snapshot attempt timed out, so this report does not claim a new before/after checksum comparison of that installation. Preservation here is established by keeping all mutation/testing actions away from it, together with migration and seal-compatibility regressions.

Device tests use a separately created AVD named `disposable` on emulator-5586 and generated/fixture evidence. Cloud verification uses a temporary account in the already configured desktop Firebase project. No existing user evidence is used for upload tests. No Firebase rules, bucket settings or desktop source code were changed.

Recorded microphone input, prerecorded speech inference, emulator operation, desktop verifier compatibility and physical-device qualification are separate claims. The emulator reported that its PulseAudio input driver could not initialize. Prerecorded speech fixtures cannot establish live microphone transcription accuracy. Physical-phone testing, manufacturer-specific camera/codec hangs, sustained long recordings, recognition accuracy in real conversations and overall production readiness remain outside the verified boundary. Other readiness findings remain open unless separately addressed.

Seal version 2, its canonical metadata/hash algorithms, media protection, incident/chunk/bookmark/ledger models and package export format are unchanged; see `seal-compatibility-source-check.json`. Existing seals are never regenerated to work around speech failure.
