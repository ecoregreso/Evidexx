# EVIDDEX R1 and R2 implementation review

Date: October 12, 2026, America/Los_Angeles.

**Conclusion: the previous pass fixed the original queue-overflow and discarded-job-handle defects, but R1/R2 should not have been marked fully remediated.** This review reproduced a new race that seals media without submitting it for transcription, found gaps in shutdown completion and retry feedback, and identified qualifications missing from the test report.

This is a review of the R1/R2 implementation and its necessary recording, transcription, recovery, service, UI, cloud and verifier connections. It is not a repeat of the whole product/security audit. The other readiness findings remain open. Application source and the existing installed app, recordings, transcripts, seals and private backups were not changed. New writes are audit documents, diagnostic test sources and temporary generated JVM test outputs. No emulator was installed or reset, no live account was used, and no cloud evidence was uploaded in this review.

## Findings

### A1 — High: Stop can skip the last saved segment and still seal the record

**Classification: newly introduced regression; deterministically reproduced against the production engine and real temporary Room database.**

The durable speech feeder queries a segment, and only afterwards checks whether capture input is closed. A legal scheduling sequence is:

1. The feeder queries the next index and gets no row yet.
2. Before that suspended query returns to the feeder, Stop commits the final segment and closes input.
3. The feeder resumes with its earlier empty result, sees closed input and exits without querying again.
4. The attempt becomes `COMPLETE`. Sealing checks that state, but never checks that every final chunk was submitted/processed.

The probe delays only delivery of a real empty DAO query result. The recorder then saves its final segment through the normal engine callback. The unmodified finalization code produces:

```text
LAST_CHUNK_RACE chunks=1 submitted=0 processed=0 state=COMPLETE sealed=true
```

The existing integrity verifier also accepts this record. Its hashes correctly authenticate the retained media and text; they do not establish that ASR processed all the media. Media is still present, but speech from the skipped segment is missing from the sealed transcript. Because recovery refuses to rewrite a sealed incident, the ordinary retry control cannot repair that transcript. This finding does not establish that any of your existing recordings experienced the race.

Code: [empty-result/closed-input decision](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:168), [publishing COMPLETE](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:185), [sealing gate](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:320).

**My mistake:** I replaced the throwing queue with a database feeder but did not make end-of-input detection consistent with the final committed chunk count. The tests emitted chunks before checking Stop, or awaited a gated transcriber; none paused an empty database read across the final commit. I also omitted an independent processed-count/coverage assertion before marking the attempt complete and sealing.

**Required correction:** coordinate input closure with an authoritative final segment count, recheck empty results after closure, and refuse COMPLETE/sealing unless every expected segment was acknowledged. Retain this exact interleaving as a regression. Existing sealed records must remain immutable; correcting any already sealed incomplete transcript requires a separately authenticated supplement, not silent resealing.

### A2 — High: video resource ownership does not cover the whole asynchronous camera lifecycle

**Classification: source-confirmed incompleteness in R2; hardware failure not reproduced in this review. The callback patterns predate the latest pass, but that pass claimed the broader ownership requirement was complete.**

Retaining the capture job after timeout is correct. However, `isTerminated` also trusts a boolean set after synchronous cleanup calls and handler-thread exit. Two remaining paths undermine the claim that native camera ownership is conclusively released:

- `CameraDevice.close()` is asynchronous. The recorder calls it and quits the camera callback thread without tracking `StateCallback.onClosed`. Android documents that the closed callback marks full shutdown and availability for reopening. Finishing the coroutine/thread does not independently establish that acknowledgment. [Android CameraDevice contract](https://developer.android.com/reference/android/hardware/camera2/CameraDevice#close()).
- `onOpened` and `onConfigured` use `if (continuation.isActive) continuation.resume(value)` without cancellation-safe resource handoff. Cancellation after resume is scheduled but before the suspended caller receives the value can leave `camera` or `session` unassigned. The outer cleanup then has no reference to that returned object. Kotlin explicitly documents this resource-return race and the cancellation handler required to close an undelivered resource. [Coroutine resource handoff contract](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/suspend-cancellable-coroutine.html).

Code: [termination predicate](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:43), [camera and session callback handoff](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:99), [cleanup and thread shutdown](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/VideoChunkRecorder.kt:202).

**My mistake:** I treated job completion, successful close calls and thread termination as sufficient resource-release evidence. The timeout test injects a coroutine job and leaves the native-resource flags at their defaults; it exercises job ownership but not camera-open cancellation, delayed camera-close acknowledgment or native resources. Passing that test did not establish the broader shutdown claim.

**Required correction:** track resources from callback arrival, close undelivered resources on cancellation, and retain ownership through camera-close acknowledgment with a bounded wait and explicit unresolved state. Test those callbacks and delayed closure independently before repeating device/OEM qualification.

### A3 — Medium: the speech deadline does not bound the complete Stop operation

**Classification: reproduced limitations; unbounded audio Stop predates the latest pass, while the cancellation/journal coupling is in the new feeder.**

There are two distinct waits:

- `AudioChunkRecorder.stop()` joins its recording job with no deadline. The engine awaits it before entering its speech timeout and before evaluating unresolved capture. With an injected unfinished job, production audio Stop was still waiting after **120,000 milliseconds of virtual time**. This is a fault-injection test, not an observed physical microphone hang. The normal short audio tests do not cover a blocked file callback, database operation or native cleanup.
- When the speech timeout fires, finalization cancels and then joins the speech job. That job's error path runs a journal write in `NonCancellable`. A slow/blocked journal write therefore holds the join beyond the stated speech-drain budget. An isolated DAO-delay probe used a 100 ms configured budget and still had `isFinalizing=true`, `shutdownUnresolved=false` after another 500 ms; releasing that write allowed Stop to finish pending.

Code: [audio Stop](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/AudioChunkRecorder.kt:103), [capture wait before speech budget](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:293), [cancellation join](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:315), [noncancellable journal wait](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:195).

**My mistake:** the report explained the 15-second speech budget but did not make clear that other awaits could still leave the UI in FINALIZING. I tested slow ASR with a responsive database and a cooperative fake audio Stop. That omits storage contention, which the earlier R6 audit had already identified.

**Required correction:** give capture and journal shutdown explicit ownership/deadline states. On a deadline, report unresolved work and retain ownership/media; do not abandon required writes, pretend cleanup succeeded or allow another capture. Test storage stalls alongside ASR stalls.

### A4 — Medium: long background recovery has no foreground-service timeout handler

**Classification: source-confirmed missing platform wiring; not exercised on a device in this review. Newly added recovery service path.**

Recovery starts a `dataSync` foreground service. The app targets API 36. Android 15+ limits background dataSync service time to six hours within its applicable 24-hour accounting window and invokes `Service.onTimeout(int, int)` at the limit; the service must stop promptly or Android raises a service failure. The implementation has no timeout override. A progressing replay may run indefinitely across per-segment deadlines, so the 180-second segment timeout does not enforce the platform budget. [Android foreground-service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout).

Code: [foreground recovery start](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:79), [service lifecycle ending without timeout handling](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:187), [per-segment replay wait](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:310).

**My mistake:** I added foreground protection and tested a short background replay, but did not wire or test the platform's termination callback. “Foreground recovery works” was too broad for long backlogs.

**Required correction:** handle platform timeout by preserving pending work, ending foreground ownership promptly and providing a truthful resumable/manual-retry state. Exercise a shortened platform timeout on a disposable device. Do not test this by changing settings on the existing evidence device.

### A5 — Medium: Retry can be visibly available but silently rejected

**Classification: source-confirmed UI/service regression introduced when retry moved into the service.**

When record A is recording or recovering, open a different unsealed record B. The detail screen computes `capturing` only for B, so it still offers Retry. The service then sees the globally busy engine and returns without a result, error or toast. The UI now only observes whether sending the service intent throws; it no longer awaits `recoverAndSeal()` or displays the previous “Finish the current recording first” exception. Other service-side recovery-start exceptions are also swallowed.

Code: [record-specific busy test](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:123), [retry button and intent-only error handling](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:342), [silent global-busy return/catch](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/service/ForensicRecorderService.kt:79).

**My mistake:** I moved execution to the foreground service but left the old per-record button condition and removed the result-delivery path. I tested one idle-engine retry, not competing records or startup rejection.

**Required correction:** make global busy state visible, disable/explain unavailable retry, and report service admission/rejection and execution failures for the requested incident. Keep an explicit result path after the screen backgrounds.

## What the earlier tests actually established

The retained **72 JVM results and 8 Android results are real**. Their coverage does not justify the previous blanket remediation status.

1. The JVM queue test uses fake capture and ASR with a real database. It establishes that more than 24 saved segments do not throw from the former speech queue, and that cloud-change callbacks still occur. It does not measure actual microphone continuity during storage stalls.
2. The video timeout test exercises production `stop()` with an injected unfinished Job. It establishes retained job ownership and repeated-Stop behavior. It does not operate the camera, codec, surfaces or asynchronous camera-close callbacks.
3. Four emulator capture tests call `finishPendingTestTranscript()` before asserting a seal. That helper can reopen the activity and attempt foreground recovery up to three times. Therefore “test passed” may mean Stop followed by automatic test-only retry. The saved summary does not record which branch was taken. It does not independently prove immediate sealing from the original Stop action or uninterrupted background-only sealing. See [audio helper calls](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/RecorderServiceTest.kt:66), [video helper call](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/VideoEvidenceTest.kt:88), [test-only recovery helper](/home/joe/Downloads/EVIDDEX-App/app/src/androidTest/java/com/example/TestVaultSetup.kt:15).
4. The MP4 speech fixture raises its engine deadlines to 600 seconds. It tests recognition, speaker labels and authenticated text, not the production 15-second Stop budget. The prior report disclosed fixture speech, but should also have emphasized this distinct timing configuration.
5. The cloud test uses a separate injected engine and checks after Stop and after recovery. It tests pending upload, final package and hashes. It does not exercise active recovery-state rendering from the application's actual engine during upload. The desktop test exercises the unchanged verifier module, not a fresh browser sign-in/UI flow; that limitation was correctly disclosed.
6. Live human microphone transcription and physical-phone/OEM qualification remained unverified. The report was correct to say so. No new evidence in this audit changes that boundary.

**Reporting mistake:** I promoted passing component/scenario tests into “R1/R2 remediated.” A better statement would have been “the original failure mechanisms are repaired; producer-close races, native resource acknowledgment and failure-state delivery still need qualification.” Test names and helpers must not conceal the distinction between immediate success, pending-with-retry and a failed attempt.

## What remains correctly wired

- Completed media goes through protection, hashing and committed chunk registration before the ASR wake-up. The old direct capture-to-throwing-speech-queue path is removed.
- ASR model/submission failures are separated from capture. Durable pending work comes from the chunk table; the in-memory ASR handoff is bounded. The existing whole-script strings and general writer/resource contention remain broader scaling concerns.
- Replay stages replacement speech and retains previous text/attempts locally; failed/paused replay does not replace the incident script. The ordinary retry paths and migration regressions remain green.
- Media and speech callbacks use per-recording ownership checks. Duplicate Stop shares a result, and duplicate Start no longer changes an active video's service type.
- A video job that survives its Stop deadline remains owned; new capture is blocked. A2 concerns resource lifecycle edges that this check does not cover.
- Seal version 2 and the canonical metadata/media verifier/export code remain unchanged. Existing seals are not rewritten. A1 is a completeness error before sealing, not a failure of hash comparison after sealing.
- The required progressive upload hook remains called after completed segments even if ASR fails. This does not promise instantaneous cloud durability or fix the previously open multi-device restore and desktop-vault issues.

## Verification and preservation from this review

See [CHECKS.md](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/CHECKS.md) for fresh command results, reproduction boundaries, source hashes and retained logs. The audit probes are diagnostic: passing them reproduces the undesirable behavior; it is not a remediation pass.

All **107 recorded application/test source hashes** still match the previous verification. The previous 72-test evidence was counted from its XML files. Original-device evidence was not accessed in this review. No fresh checksum claim about the installed evidence is made.

**Build artifact identity changed during the review.** At the final check, both APKs under the canonical `app/build/outputs/apk` paths differed from the prior recorded hashes and sizes, with modification times at 09:22:29 UTC on October 12. This audit ran JVM test tasks through a separate temporary build directory and did not request APK assembly. The cause of that replacement is unestablished. The copies retained under `/tmp/eviddex-r1-r2-build/outputs/apk/` still exactly match the previously device-tested artifacts. A different APK hash does not establish a functional regression, but the previous device results must not be attributed to the current canonical files without reconciling their build identity. Both sets of hashes are retained in the verification summary; neither set was overwritten to hide the discrepancy.

The first combined JVM run had 75 tests with one failure caused by uncaught SQLCipher startup errors in the host JVM before the existing video test began. A fresh separate baseline run passed all 72 existing tests. The audit-only test application was then isolated from native application startup for a separate probe run. These are reported separately rather than merging them into a fictitious 75-test clean pass.

## Corrections to make next

1. Fix A1 first, with final-chunk coverage as a sealing invariant and the controlled empty-query interleaving retained as a regression.
2. Finish R2 ownership across camera-open cancellation and close acknowledgment; extend shutdown tests beyond a Job handle.
3. Address A3's waits and A4's platform timeout without discarding evidence or relinquishing ownership early.
4. Restore retry admission/error feedback across the UI/service boundary.
5. Split immediate Stop, pending Stop, explicit user retry and background completion into separate device tests, with recorded initial/final states. Isolate JVM app startup so native errors cannot contaminate unrelated tests.

This pass identifies and reproduces the gaps; it intentionally does not modify production implementation. The corrected R1/R2 assessment is **partially repaired, still open**. This report supersedes the earlier “remediated” status; earlier reports and logs remain intact as historical records. Public production readiness remains unestablished.
