# EVIDDEX-App wiring corrections — final validation record

The final tested artifacts passed **117 JVM tests**, **11 core API 35 emulator tests**, **one real Android foreground-timeout test**, both cloud scenarios and both desktop verifier checks. Lint reported **0 errors and 90 warnings**. The verified scope is A1–A5 recording/transcription/recovery wiring; wider production-readiness issues, physical microphone behavior and desktop browser UI remain outside this acceptance.

**Source-restoration/build identity: verified.** At approximately 06:51, a workspace re-import restored eight earlier source versions and an older source/evidence inventory after runtime validation. The exact retained postimages were restored. All **28 changed-file Git postimages** and **124 frozen source/configuration hashes** now match. A full Gradle invocation succeeded in **22 seconds**, with **1 task executed and 93 up-to-date**; it reused the matching previous unit-test execution rather than claiming a second fresh 117-test run. The retained raw XML has been refreshed and independently sums to **117 tests, zero failures/errors/skips**. Both production and instrumentation build outputs, and copied normal-build outputs, match the device-tested APKs byte for byte, so the same runtime evidence applies without repeating an identical device run. See [source-restoration-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/source-restoration-verification.json), [postimage identities](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/source-restoration-postimages.json) and [restoration build log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/source-restoration-build.log).

## Final results and artifacts

| Check | Result | Evidence |
|---|---|---|
| JVM tests | 117 tests, 0 failures/errors/skips; 17 suites | [unit-summary.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/unit-summary.json), [build log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/build-and-unit-tests.log); refreshed raw XML matches the summary |
| Android lint | 0 errors, 0 fatal findings, 90 warnings | [lint-results.xml](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/lint-results.xml) |
| Source restoration | 28 postimages/124 frozen hashes match; full Gradle invocation green; reused matching 117-test result; both APKs identical | [restoration verification](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/source-restoration-verification.json) |
| App/test packaging | Successful for the tested artifacts | [build log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/build-and-unit-tests.log), [final test-harness build](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/final-test-harness-build.log) |
| Core emulator checks | 11 passed, 0 failures/skips; 225.379 seconds | [device-tests-final.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/device-tests-final.log), [install/runner log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/device-harness-final.log) |
| Real Android data-sync timeout | 1 passed; 18.275 seconds; setting restored | [platform-timeout-test.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/platform-timeout-test.log), [configuration receipt](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/platform-timeout-configuration.json) |
| Pending-speech cloud fixture | Pending media saved; explicit recovery produced verified sealed download | [pending-cloud-result.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/pending-cloud-result.json) |
| Actual progressive cloud recording | Real app engine/camera/audio saved media while recording; original Stop sealed 4 segments; verified cloud package | [progressive result](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/result.json), [recording receipt](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/progressive-receipt.json) |
| Desktop fixture verifier | Pending 1 segment accepted; sealed 1 segment accepted; altered media/transcript rejected | [desktop-fixture-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-fixture-verification.json) |
| Desktop progressive verifier | Pending 1 segment accepted; sealed 4 segments accepted; altered media/transcript rejected | [desktop-progressive-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-progressive-verification.json) |
| Compatibility contracts | 5 retained format/database/crypto/export files unchanged | [preservation-contract-hashes.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/preservation-contract-hashes.json) |
| Disposable cloud cleanup | Created account removed; 158 objects/37 evidence documents removed; readback zero and account absent | [cleanup result](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/cloud-cleanup-result.json), [cleanup verification](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/cloud-cleanup-verification.json) |

Historical failures remain in their own logs. They are not replaced with later passing results.

## Build and JVM commands

Working directory: `/home/joe/Downloads/EVIDDEX-App`. The coordinated Gradle run uses existing offline dependencies and [temporary-build.init.gradle](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/temporary-build.init.gradle), which directs generated output to `/tmp/eviddex-r1-r2-build`.

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I docs/wiring-fixes-2026-10-12/temporary-build.init.gradle \
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The app source remained fixed while the final test-only readiness corrections were rebuilt into the instrumentation APK. Tested app and instrumentation identities below are separate from any earlier normal-build-folder APK.

New component coverage includes:

- `RecordingOwnershipRegressionTest`: audio/video final-row SELECT race, independent seal coverage, initialization/capture/journal deadlines, late media ownership, staged-script preservation, pause versus admitted commit, microphone release when capture never starts and immutable final request/result identity.
- `CameraOwnershipTest`: real await adapters under cancellation before/after callback delivery; late devices/sessions, rejected requests, configure failure, error/disconnection, close failure and acknowledgment-gated termination.
- `RecoveryServiceLifecycleTest`: actual service paths through controlled operations, busy admission, foreground refusal, duplicate/stale requests, notification identity, platform timeout, unexpected destruction, process-reopened receipts and late final commit/failure reconciliation.
- `SpeechLeaseRecoveryTest`: immediate retry waits cancellably for the native model's current owner; cancellation cannot release another worker's lease.

Existing recording, migration, integrity, transcript parsing, resampling, speaker clustering and media timeline checks remain in the combined suite. Component Robolectric tests use plain Application when production SQLCipher startup is outside their purpose. Callback fakes establish ownership behavior; they do not establish physical vendor-camera behavior.

## Device identity, selection and capture outcomes

The dedicated disposable target was **emulator-5586**, AVD **eviddex-wiring-20261012**, Android **API 35**, **x86_64**. Its installed production APK matched the tested production hash. See [installed-identity.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/installed-identity.json).

The final [device runner](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/device-runner.py) installed the tested app/test APKs with `adb -s emulator-5586 install -r` and ran this selection:

```text
com.example.RecorderServiceTest
com.example.VideoEvidenceTest#backgroundVideoStopReportsSealOrPendingRetryAndSealsExactlyOnce
com.example.VideoEvidenceTest#mp4SpeechUsesProductionStopBudgetThenExplicitRetryAndVerifiesTwoSpeakers
com.example.VideoEvidenceTest#onScreenVideoStopReportsSealOrPendingRetryWithAutomaticAudioAndDetectsTamper
com.example.PendingRetryUiTest
com.example.SpeechLanguagesTest
com.example.LiveTranscriptScriptTest#firstFiveSecondSegmentProducesWordsWithoutStopOrMoreAudio
com.example.PendingSpeechCloudTest
com.example.LiveProgressiveCloudTest
```

The exact invocation uses the comma-joined selection as `-e class`:

```bash
adb -s emulator-5586 shell am instrument -w -r -e class '<selection above, comma joined>' \
  com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
```

This selected 11 tests and excluded the optional virtual-microphone injection test. There were no skipped tests in the final selected suite. The emulator host microphone remained disabled/silent; no live human-speech microphone claim follows from these runs.

The helper records original Stop before reopening an activity or requesting recovery. Sealing requires journal COMPLETE, processed count equal to every saved segment and valid integrity. Pending requires registered/readable media, an explanatory PENDING journal and no ledger block. Ordinary Stop is measured before verification reads/hashing against a 90-second total bound. Fault cases separately assert unresolved ownership and blocked restart.

Final measured outcomes, from [capture-stop-outcomes-final.jsonl](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/capture-stop-outcomes-final.jsonl):

| Original Stop | Saved segments | Processed | Outcome | Elapsed |
|---|---:|---:|---|---:|
| On-screen audio | 2 | 2 | Sealed | 1,093 ms |
| Background notification audio | 2 | 2 | Sealed | 999 ms |
| Background notification video | 1 | 1 | Sealed | 2,853 ms |
| Native two-speaker MP4 fixture | 1 | 0 | Pending | 18,610 ms |
| On-screen video | 1 | 1 | Sealed | 2,322 ms |
| Actual audio A during busy-Retry UI check | 2 | 2 | Sealed | 1,379 ms |
| Actual progressive cloud video | 4 | 4 | Sealed | 2,688 ms |

The MP4 fixture then sealed through **one explicit retry**, with 1 saved/1 processed segment. The deliberately prepared pending UI/cloud fixtures also recorded initial pending and separate successful retry phases. Logs distinguish `initial_stop`, `explicit_retry` and `platform_timeout`; `submittedChunks=null` explicitly states that submission count is unavailable rather than inventing it.

The real A5 UI check verified B's disabled Retry and explanation while actual audio A was recording, unchanged B journal/media, then enabled Retry and actual native recognition/sealing after A stopped. The separate background UI retry remained active after its activity went to background and retained media plus completion feedback.

Video verification exercised Compose navigation through the actual Vault/record, playback controls and the native clock advancing, alongside decoded video frames and real audio/video sample checks. The saved screenshots are **blank because the app uses FLAG_SECURE** and are **not visual proof**. Runtime controls, native playback clock and media decoding establish the observed behavior.

## Actual Android timeout and resource release

The [platform runner](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/platform-timeout-runner.py) saved `device_config get activity_manager data_sync_fgs_timeout_duration`, observed original **null**, temporarily set **1000 ms**, ran the gated test and deleted the override afterward. Readback confirmed restoration to null. This follows [Android's documented timeout testing procedure](https://developer.android.com/develop/background-work/services/fgs/timeout).

```bash
adb -s emulator-5586 shell device_config put activity_manager data_sync_fgs_timeout_duration 1000
adb -s emulator-5586 shell am instrument -w -r \
  -e foregroundTimeoutTest true -e class com.example.RecoveryPlatformTimeoutTest \
  com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5586 shell device_config delete activity_manager data_sync_fgs_timeout_duration
```

The real Android callback test passed in **18.275 seconds**. It verified prompt foreground-service/notification teardown, a persisted Android-specific paused receipt and eventual pending state preserving the original single media segment. This is distinct from host tests that directly invoke the callback.

After runtime checks, [service state](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/final-service-state.txt) showed no active recorder service, [camera state](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/final-camera-state.txt) showed an empty active-client list, and [power state](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/final-power-state.txt) showed no active EVIDDEX recorder wake lock. Historical acquire/release records in the power log are not active leaks. The dedicated test AVD was stopped after verification.

## Native recognition boundaries

Prerecorded human-speech fixtures exercised English/Spanish recognition, immediate language changes, overlap/speaker estimates, first-segment text before Stop and returning-speaker attribution. The MP4 fixture used production Stop/recovery timeouts and demonstrated honest pending followed by explicit recovery.

One short tail of an English two-speaker fixture was rendered as `オーソ` with an unknown speaker. Preserve the raw transcript and qualify this short-fragment recognition/language-attribution limitation. Expected-word and speaker-return assertions do not prove perfect transcription, language classification or detection of all human speech. Labels remain acoustic estimates. Silent emulator capture verifies recording and cloud bytes, not physical-microphone recognition accuracy.

## Progressive cloud, pending cloud and desktop

The single new disposable account used the already configured desktop/native Firebase project. Credentials stayed in private temporary/device files; no tokens or passwords belong in retained public artifacts. Firebase rules/settings/buckets, existing accounts and existing user data were outside the test mutations.

**Actual progressive recording:** the real app engine/native camera/audio published a SERVER index with `captureState=recording` while capture remained active and unsealed. The pending manifest covered **1 segment**. Its first downloaded MP4 was **304,579 bytes**, matched cloud metadata/SHA-256 and local plaintext bytes, and contained audio and video. The original Stop then sealed **4/4 processed segments** without explicit retry. The downloaded final cloud ZIP matched its acknowledged hash and retained the earlier cloud-saved segment and final transcript/seal.

Retained proof: [recording receipt](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/progressive-receipt.json), [pending manifest](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/pending-manifest.json), [first MP4](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/cloud-first-segment.mp4), [sealed package](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/sealed-cloud-package.zip), [result](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/progressive-cloud-proof/result.json).

The current Firestore schema has no `mediaObjects` array. The media object's production key was derived exactly from the manifest/implementation: `users/<created-uid>/evidence/<incident-id>/chunk_0_<content-sha256>.mp4`. The proof preserves the actual key and receipts.

**Pending-speech fixture:** injected speech failure left one segment pending and cloud-backed. Deliberate injected transcript recovery published a sealed package with matching hash. This verifies wiring under speech failure; generated text does not establish recognition accuracy. Retained [pending manifest](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/pending-cloud-manifest.json), [sealed ZIP](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/pending-cloud-sealed-package.zip) and [result](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/pending-cloud-result.json).

**Desktop module:** the actual unchanged `nativeEvidenceIntegrity.ts` accepted pending/sealed fixture media and pending/sealed progressive media. Both checks rejected altered pending media, altered sealed media and altered sealed transcript. These verify cross-platform package/manifest compatibility. Desktop browser sign-in, cloud-list navigation and browser playback were not exercised and remain unverified.

Working directory: `/home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)`. Retained scripts and results:

```bash
node --import tsx /home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-fixture-verifier.mjs
node --import tsx /home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-progressive-verifier.mjs
```

The scripts expect their named extracted package directories under `/tmp`; reconstruct those from the retained ZIPs before reproducing. Results: [fixture verification](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-fixture-verification.json) and [progressive verification](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/desktop-progressive-verification.json).

After all tests, narrowly guarded cleanup verified the exact newly created identity, removed **158 UID-scoped evidence objects**, **37 evidence documents** and that account, then independently read back **0 objects**, **0 documents** and **account absent**. The private credential file was removed. Original accounts/data and project configuration were not cleanup targets. Downloaded local proof files remain retained.

## Tested and delivered artifact identity

| Artifact | SHA-256 |
|---|---|
| Tested production debug APK | `31ef156dc1edca27c0f5a8634e895617f9a67500c2941c10323b386c7892bf47` |
| Tested instrumentation APK | `9a0bdd7961cec3452e7f2e97a0e9e6429ba081893feb35c36c816a82f87adf61` |
| Installed production base APK | `31ef156dc1edca27c0f5a8634e895617f9a67500c2941c10323b386c7892bf47` |
| Pending-cloud fixture manifest | `eeae1b57bbf05d58082b599d05ddaf8d0517f7e23dcbaf6039400ec883c4d6c2` |
| Pending-cloud fixture sealed ZIP | `bf8cdd8f6dfb23b19feda46370f57136ed3fc91c5e2b6aa7ddcf9bf8893d9638` |
| Progressive pending manifest | `ee1b31dc25829856d64f34022c746f588004a333d907d22063a850d0085eea3e` |
| Progressive first cloud MP4 | `4b7cc3b76d211d6869d21fbbe05118d8e29816b26997b457879d1dab9be536b6` |
| Progressive sealed ZIP | `9795492ba08f793c09e8f8cefe2bda79bd93553e5d33bf92328bde38a4ab3137` |
| Desktop verifier source | `2d94554c66704a56bb8f4cff60ac2a88513b92fa7104d4cb1dfc6c59702d918c` |

[tested-apk-hashes.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/tested-apk-hashes.json), [installed-identity.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/installed-identity.json) and [delivered-apk-hashes.json](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/delivered-apk-hashes.json) record the tested, installed and copied normal-build-folder identities. The post-re-import source-restoration Gradle invocation and artifact comparison also passed, as recorded at the top.

## Historical failures and why they occurred

| Development failure | Cause and correction | Retained evidence |
|---|---|---|
| Camera rejected-request unit assertion | Coroutine stack-trace recovery copied the thrown exception, so reference-identity assertion was incorrect. Compare type/message and actual release state instead; this was a test assertion error. | [development-first-run.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-first-run.log) |
| Native immediate retry rejected previous worker | Native inference still owned the model after cancellation; production lease handling now waits cancellably. | [development-device-first-run.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-device-first-run.log) |
| Playback expected original Stop modal after recovery | Service recovery does not produce that original callback dialog; follow real Vault route. | [development-device-first-run.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-device-first-run.log) |
| Instrumentation tests inferred non-void return | Expression bodies inferred an unsuitable return type; corrected Unit/void signatures. Class initialization failures provided no feature coverage. | [development-device-test-signatures.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-device-test-signatures.log) |
| Compose substring assertion and video-node race | Assertion incorrectly required full text and acted before rendered detail state; fixed substring flag and explicit waits. | [development-device-ui-synchronization.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-device-ui-synchronization.log) |
| Retry clicked before Room detail emitted its button | Added rendered-node waits before both retry actions; failure happened before sending recovery, so it was not service-admission failure. | [development-device-room-readiness.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-device-room-readiness.log) |
| Integration callback type/interface build failures | Coordinated explicit engine type and final request/status interface; intermediate builds were not release artifacts. | [development-callback-type.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-callback-type.log), [development-concurrent-compile.log](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/development-concurrent-compile.log) |
| Earlier host SQLCipher startup leakage | Component tests invoked production native startup unnecessarily; plain Application isolates component coverage while device tests exercise real startup. | [prior audit checks](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/CHECKS.md) |

The original audit/remediation reports and all development logs remain preserved. [capture-stop-outcomes-all-development.jsonl](/home/joe/Downloads/EVIDDEX-App/docs/wiring-fixes-2026-10-12/capture-stop-outcomes-all-development.jsonl) retains development outcomes separately from the final extracted sequence.

## Preservation and remaining limits

The database schema and existing seal/metadata/media/export contracts were not changed; five files match their earlier hashes. Migration and integrity compatibility checks passed in the tested suite. Original user recordings/private backups and the original emulator/device were not test targets. Tamper checks altered only disposable test records, restored their bytes/text and retained their media. No existing seal is automatically rewritten or recertified.

Scoped runtime evidence is green. Source/evidence-restoration and rebuilt identity after the workspace re-import also passed. Wider production-readiness findings, physical-device microphone/camera acceptance, perfect bilingual/multiple-speaker detection, long-duration vendor lifecycle behavior and desktop browser UI are not certified by these tests.
