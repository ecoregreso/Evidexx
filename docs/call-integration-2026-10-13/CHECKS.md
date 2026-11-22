# EVIDDEX call integration checks October 13 2026

This packet separates source/compatibility checks, automated component checks, real Android recording, native/cloud package interoperability, actual desktop browser behavior and unpassed live microphone input. It does not turn an eventual seal or a diagnostic pass into a successful original Stop/live-speech claim.

**Final status:** native UI/cloud and desktop access checks passed. Live microphone speech remains unverified because the host’s emulator audio runtime delivered near-silence. Disposable cloud cleanup, credential removal, runtime teardown and installed/delivered source/artifact reconciliation are complete. No live speech or physical call success is inferred from the passing silent-input capture tests.

## Test environment and identities

- Native checkout: `/home/joe/Downloads/EVIDDEX-App`.
- Desktop checkout: `/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)`.
- Bundled Android SDK: `/home/joe/1Deep/Android/Sdk`; dedicated disposable API 35 emulator: `emulator-5586`.
- Native package: `com.aistudio.eviddex.rkqvwz`; instrumentation runner: `com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner`.
- Temporary app/test build output: `/tmp/eviddex-call-build`, selected through `/tmp/eviddex-call.init.gradle`. This keeps verification output isolated from the canonical output until tested artifacts are delivered.
- One new disposable `eviddex-wiring-call-…@example.invalid` Firebase identity, provisioned outside the app. Instrumentation reads only its private `files/cloud-test.json`; secrets are not command-line arguments, report output or repository files.
- Existing configured Firebase project, named Firestore database, bucket, rules and CORS settings were preserved. Real browser cloud verification used the already permitted `http://localhost:4173/` origin.

The tested debug app SHA-256 is `bfb99e20e5b31dec4aaabb7a3ee1b7a2fed490816ac8f0872eb8166ec9f8fa87`. Signer certificate SHA-256: `c9a0efcebdb4e75df23a14affc57d5e811f35a3389f5775cd796d82a5ab9f796`. The [installed comparison](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/installed-identity.json) and [delivered comparisons](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/delivered-artifacts.json) match. Instrumentation SHA-256 is `2f8bbff88a15b8d338a4b0a1e5b0bcc040861b4c4fcbfce69707d050578a0c94`. The Call UI pass preceded addition of the read-only diagnostic class; its tested production APK and test-method source remained unchanged. These are debug artifacts, not production release certification.

## Native build, unit tests and lint

Equivalent verification command, run from the native checkout:

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I /tmp/eviddex-call.init.gradle \
  :app:testDebugUnitTest :app:lintDebug \
  :app:assembleDebug :app:assembleDebugAndroidTest \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The frozen build passed in **3m 41s**. Raw JUnit aggregation reports **140 tests, 0 failures, 0 errors, 0 skips**. Lint reports **0 errors and 60 warnings**. The [final reconciliation build](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/final-reconcile-build.log) succeeded in 31 seconds, reused the unchanged 140-test result and kept both APK hashes unchanged. Raw JUnit XML, lint, source hashes and build logs are retained beside this report. A successful build is source/component evidence; it does not by itself establish telephone capture, physical microphone behavior or browser playback.

Added meaningful native cases cover strict call metadata, admission/affirmation timestamps, exact request feedback, caller/script metadata seal protection, rejection before capture for invalid/unaffirmed context, stale/redelivered service actions, unrelated recorder ownership and local notice success/failure/interruption. The existing media ownership, final-segment processing coverage, V2 integrity, bounded Stop and recovery suites remain in the combined 140-test run.

All **12** baseline preservation comparisons remain unchanged in [preservation-contracts.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/preservation-contracts.json). The native database schema, encryption, seal, verifier, exporter, Firebase configuration, Gradle app configuration, keystore and four native models are byte-identical to the repaired baseline. No Git LFS pointer assets or replacement signing key from the uploaded snapshot were used.

## Original device batch and corrected call UI checks

The initial selected batch contained the two new Call UI tests plus nine existing recording/recovery/speech tests. **Nine existing tests passed, two Call UI assertions failed, and the batch was failed.** The raw [device-core.log](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/device-core.log) ends with `Tests run: 11, Failures: 2`; adb command exit zero alone did not count as success.

Both failures targeted the tagged status-badge container for a text assertion. Its displayed text lives in child semantics. The corrected harness checks the intended descendant text, preserving production rendering and behavior. The separate [call-ui-final.log](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/call-ui-final.log) ends with **`OK (2 tests)`**, JUnit time **39.437 seconds**. The external runner's 42.615-second duration includes launch/transport overhead and is not the JUnit duration.

Reproduction after installing the tested app and instrumentation APKs with `adb install -r`, on the dedicated disposable emulator:

```bash
/home/joe/1Deep/Android/Sdk/platform-tools/adb -s emulator-5586 shell am instrument -w -r \
  -e class com.example.CallCaptureUiTest \
  com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
```

The two checks exercised actual app navigation and the real microphone/evidence engine:

1. **Owned manual call evidence:** Start disabled before affirmation; optional caller/title inputs, outgoing direction and requested local notice; immutable request/context before native-ready state; actual registered WAV bytes; local notice requested/started/ended; a saved user bookmark; original bounded Stop; exact persisted metadata/script; V2 tamper rejection against only that disposable incident; exported media/package/script; saved Vault context rendered.
2. **Unrelated recording protection:** actual audio recording A kept Call Start disabled and exposed no Call Stop/bookmark action; stale incident actions did not change A or its bookmarks; after A's own Stop completed, Call Start became available again.

The manual call result incident was `a6019b2d-d9ff-4160-9eb5-68f1ebd741ff`. Original Stop sealed **2 WAV segments with 2 processed segments** in **1,726 ms**; no implicit retry was used. Its retained [UI result](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/call-ui-verification/a6019b2d-d9ff-4160-9eb5-68f1ebd741ff/result.json) explicitly says physical telephone capture and live human speech were not verified.

Existing core outcomes include the MP4 speech fixture returning pending after **20,301 ms**, preserving one media segment and an explanatory journal with zero completed segments. A distinct `explicit_retry` then sealed the same one segment with one processed segment. See [capture-stop-outcomes-current.jsonl](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/capture-stop-outcomes-current.jsonl). The logger leaves `submittedChunks=null` because that metric is unavailable; it does not infer a value.

## Actual progressive call cloud save

Run only with the externally provisioned disposable account privately transferred to the dedicated emulator:

```bash
/home/joe/1Deep/Android/Sdk/platform-tools/adb -s emulator-5586 shell am instrument -w -r \
  -e class com.example.CallCaptureCloudTest \
  com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
```

The [call-cloud.log](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/call-cloud.log) ends with **`OK (1 test)`**, JUnit time **87.266 seconds**. Its external runner duration was 89.447 seconds. It used the actual foreground app engine/service and actual native microphone capture; no fixture media/transcript was injected into this cloud test.

Observed cloud incident: **`10919426-ee47-44e9-9aec-4492a84d1380`**. The private proof was pulled from `files/verification/call-cloud-a9c52087-2f9e-4602-85ce-7b4ad917e1de` without credentials. It records:

- A SERVER index with `captureState=recording`, `cloudSynced=false` and **1 saved WAV** while app capture remained active.
- Exact raw `officerOrSubjectInfo` call JSON and human-readable call context in the pending manifest/script, with local notice requested/started/ended and the user bookmark.
- A downloaded progressive WAV whose SHA-256, size and plaintext bytes matched the saved device segment; RIFF/WAVE headers checked.
- Original Stop sealed directly; **5 saved/processed WAV segments**, no explicit recovery required.
- A downloaded final ZIP matching the cloud receipt hash and retaining the previously backed-up first segment, exact context/script/bookmarks and the original V2 seal.
- Native `LedgerVerifier` valid on the local recording. The production `CloudVaultRestore.parse` validated downloaded V2 metadata/block hashes without restoring, merging, replacing or writing a ledger.

The emulator recording proves media bytes and pipeline behavior. It does not demonstrate speech from real telephone participants. Pending raw context has no final metadata seal; sealed context is authenticated by the V2 hash/canonical block checks.

| Downloaded evidence | SHA-256 |
|---|---|
| Pending manifest | `9795a33be7848b617b163e631c7f7e619631be219df8ee34cf6df3cc6a3fbcf7` |
| First progressive WAV | `6c620943c2ecb0f0feb8b6f50281284479808e3f2de7b12a6f14a0b4f48d236f` |
| Final sealed manifest | `080fbecb6edaa32f0d361985c12b119c474ac9fc0ca9e2275be93b666fcadc27` |
| Final cloud ZIP | `59463b31d516cd130e214f7e5706df8acd5f580d79565ea01500f961ecfb39bf` |
| Final script | `c70cf6da4f8940a2162e8658358635f89a9a34cad316f18a415b7de62c5f0232` |

Detailed native result: [result.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/private-verification/files/verification/call-cloud-a9c52087-2f9e-4602-85ce-7b4ad917e1de/result.json). The sibling folder contains pending/sealed manifests, first WAV, progressive receipt and sealed ZIP. The proof preserves only generated disposable evidence.

## Desktop module, metadata parser and malformed event guard

From the canonical desktop checkout:

```bash
node --import tsx scripts/test-call-capture-metadata.mjs
npm run lint
npm run build
```

The focused parser/event suite passed **45 checks**. It covers legacy/missing/malformed/future/oversized context, exact key/type/source/direction/consent/text boundaries, control characters, and integer timestamps. A deterministic valid V2 fixture is accepted by the actual production desktop verifier, while raw caller/number/direction/consent/notice/time/source modifications, script/media changes and an altered canonical metadata hash with the original block are rejected.

The event regression uses the production verifier on an unfinished manifest containing malformed bookmark notes. Pending media verifies without a final metadata seal, so the UI must separately avoid rendering arbitrary object values as React children. The pure [nativeEvidenceEvents.ts](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/nativeEvidenceEvents.ts>) preserves valid neighboring events, rejects invalid fields/times and reports omitted events without changing raw evidence or the sealed verifier. This corrects a display defect introduced by initially rendering pending bookmark values directly.

The **actual downloaded cloud package** was also tested, separately from the generated fixture. [desktop-real-cloud-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/desktop-real-cloud-verification.json) records pending media verification for **1 segment** and final V2 verification across **5 WAV segments**. It rejects **12 tamper scenarios**: caller name/number, direction, consent, notice request, affirmation time, source mode, human-readable script, local notice notes, user bookmark notes, final WAV bytes and pending WAV bytes. It verifies the actual production parser preserves the saved call context and notice outcomes.

The unchanged desktop verifier source SHA-256 is `2d94554c66704a56bb8f4cff60ac2a88513b92fa7104d4cb1dfc6c59702d918c`. Its result originally says `browserCloudAccessVerified=false` because that command-line operation did not exercise a browser. The later browser check is distinct evidence; do not rewrite the earlier result to pretend it provided that coverage.

## Actual desktop browser cloud workflow

Fresh browser verification used **`http://localhost:4173/`** and the same disposable identity/cloud incident. It exercised sign-in, the real Android cloud list's Open & verify action, downloaded media/metadata integrity, provided caller/context display, saved notice/bookmark events, script, playback and the actual ZIP download button.

Observed player evidence: playback started through keyboard control; `readyState=4`, `paused=false`, no error, initial clock **0.556437 seconds** and segment duration **5.012608 seconds**. Playback then automatically advanced to segment index **4** of **5**, ending normally with clock/duration **5.009705 seconds** and no media error. The package downloaded by the real UI had the same `59463b31…` SHA-256 as the native-verified cloud ZIP.

Retained [browser result](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/browser-proof/result.json), [detail DOM](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/browser-proof/verified-call-detail-dom.txt), [viewed screenshot](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/browser-proof/verified-call-context-and-player.png) and actual downloaded ZIP provide runtime evidence. They do not claim microphone speech accuracy or telephone-side capture.

The first browser harness used localhost port **5188**, outside the bucket's existing CORS allowlist, and could not fetch evidence. Changing the harness to the already permitted port **4173** passed. No source workaround or bucket/rules/CORS mutation was used. Preserve [initial-unsupported-origin-result.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/browser-proof/initial-unsupported-origin-result.json) separately from the passing result.

## Unpassed live microphone experiment and diagnostics

**Three** call live-microphone expected-word tests timed out after their 180-second waits. Their instrumentation totals were 204.989, 198.214 and 210.342 seconds including setup/cleanup. They are failed experiments, not passing feature coverage. gRPC streaming acceptance alone did not establish that audio reached the recorder.

Two separate read-only diagnostics passed their collection/checking tasks, but neither recognized the known fixture. The first retained diagnostic incident had **33 WAV segments, 32 exactly silent, maximum PCM peak 8, COMPLETE journal/33 processed segments, and zero recognized entries**. The second produced one spurious English `[B` fragment, not the intended human-speech words. The diagnostics preserved the original disposable evidence and exported media/journal/script rather than replacing it with fixture bytes.

Emulator logs showed Pulse audio-driver initialization failed, including after the private Pulse server was configured. A further preflight showed ALSA was not a compiled backend; explicit private Pulse routing and isolated client settings still failed before any Pulse connection appeared in socket-only tracing. No physical-device, call-participant or live recognition success follows from these diagnostics. Prerecorded English/Spanish/two-speaker tests passing establishes recognition from their media fixtures, while the live experiment still needs recorded PCM that contains the intended speech and recognized script before any success claim.

Retain the failed live test logs, injection logs, [diagnosis summary](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/development-speech-harness-diagnosis.json), read-only diagnostic results and emitted media/script/journals. The additional preflight logs `eviddex-call-emulator-alsa.log`, `eviddex-call-emulator-explicit-audio.log`, `eviddex-call-emulator-pulse-client.log` and `eviddex-call-audio-connect.trace` retain that host-runtime boundary. No further silent recognition run was treated as acceptance. The SDK option `-no-audio` disables audio support, as documented by [Android Developers](https://developer.android.com/studio/run/emulator-commandline); simply removing it did not resolve this host’s driver initialization failure.

## Cleanup and final acceptance boundary

The guarded cleanup completed against only the newly generated UID. It removed **61 storage versions** and **12 evidence documents**, verified **zero** remaining versions/documents and absent user root, deleted the temporary Firebase Auth account and confirmed subsequent sign-in was rejected. Both the private host credential file and the emulator’s credential copy were removed. See [cloud-cleanup-result.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/cloud-cleanup-result.json).

The task’s named browser, disposable emulator, two private virtual audio backends and two temporary Vite servers were stopped. The normal audio service, user devices/AVDs, old recordings, private backups and other cloud UIDs were not cleanup targets. See [local-services-cleanup.json](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/local-services-cleanup.json).

The final [verification summary](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/verification-summary.json) distinguishes every passing and unverified boundary. The final [source inventory](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/final-source-hashes.json) covers 208 files; [feature postimages](/home/joe/Downloads/EVIDDEX-App/docs/call-integration-2026-10-13/feature-changed-postimages.json) distinguish the nine modified pre-existing feature files from prior repair/IDE work. No unrelated user changes were reset.
