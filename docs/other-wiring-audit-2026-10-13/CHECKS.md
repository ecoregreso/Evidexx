# EVIDDEX additional wiring audit checks October 13 2026

This audit ran a fresh unchanged-source baseline followed by diagnostic-only failure reproductions. Production sources and delivered APKs were not rebuilt or changed. No recording device, app data, existing recording, private backup or live cloud account was modified.

## Baseline tests and lint

The build directory and Gradle project cache were redirected to `/tmp/eviddex-other-wiring-audit-20261013`. The launcher used JDK 21 and the installed Android SDK; the repository's daemon criteria still request JDK 25. Dependencies were resolved offline.

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I /tmp/eviddex-other-wiring-audit-20261013/audit.init.gradle \
  --project-cache-dir /tmp/eviddex-other-wiring-audit-20261013/project-cache \
  :app:testDebugUnitTest :app:lintDebug \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The first init script put external Kotlin probes in a Java-only source directory. JUnit XML showed **140 baseline tests and no diagnostic suite**. That baseline/lint run finished successfully in **1 minute 8 seconds**. Its 19 XML suites are retained in `baseline-junit/`; lint has 0 errors, 0 fatal issues and 60 warnings. The baseline was preserved separately before correcting the temporary Kotlin registration.

## Diagnostic probes

The corrected [init script](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/audit.init.gradle) adds the external probe directory to `android.sourceSets.getByName('test').kotlin`. The [probe source](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/OtherWiringAuditProbeTest.kt) is retained outside production/test source sets in the repository.

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I /tmp/eviddex-other-wiring-audit-20261013/audit.init.gradle \
  --project-cache-dir /tmp/eviddex-other-wiring-audit-20261013/project-cache \
  :app:testDebugUnitTest --tests com.example.OtherWiringAuditProbeTest \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The first diagnostic run passed five probes. Adding the no-sample microphone case produced the final **6 tests, 0 failures/errors/skips**, 6.758 seconds of JUnit execution and a **39-second** Gradle run. The original and final logs remain separate. The temporary init/source paths must exist to rerun the command; the copies in this report allow recreating them without editing the production app.

The probes establish these controlled outcomes:

1. The production audio recorder receives repeated zero-sample reads. Advancing Android's elapsed clock 60 seconds leaves capture-ready/recording true, zero chunks, no error and the initial `-60 dB` amplitude. The UI's low-input condition remains false. This is not physical microphone delivery or a 60-second wall-clock run.
2. Two independent engines create individually valid seals with block number 1. Production manifest parsing and the restore insertion/verifier transaction reject the combined account ledger and roll back the disposable target database. This does not contact Firebase or modify a device vault.
3. The production engine rejects the notice handler's interruption bookmark after Stop has set finalizing. The incident seals with requested/started and no terminal event. Actual sound generation and remote notice receipt are not exercised.
4. A disposable WAV with the recorder's interrupted zero-header layout retains 88,244 bytes unchanged but produces no indexed media and cannot be recovered through the ordinary retry. The file is synthetic PCM and is not a user recording.
5. A production service receives an ordinary AUDIO Start with no request ID while foreground admission is deliberately refused. It stops without a recorder error or request receipt. This uses service adapters and does not reproduce Android refusing a real foreground service on a phone.
6. A gated writer holds an AUDIO bookmark through ten seconds of advanced elapsed time. Its timestamp describes the tap at +19 ms, but its recorded offset is +10,000 ms. The final 9,981 ms discrepancy seals successfully. Capture and speech are controlled adapters; the actual engine, DAO and verifier run.

Passing these tests reproduces the unwanted behavior. The audit supplies no remediation result.

## Source findings and remaining acceptance

Desktop lock/PIN behavior, capture/storage coupling, conditional script-export lifecycle, failed-integrity filter wiring, assistant snapshot/race behavior and encryption disclosure were inspected in current source. No fresh desktop browser or physical document-picker acceptance was claimed. Physical audio loss under storage contention remains unmeasured. Export/import capability gaps, disabled cloud AI, support-email deletion, missing App Check initialization and selected CI coverage remain distinct from the six reproduced component outcomes.

The API contracts were checked against [Android AudioRecord](https://developer.android.com/reference/android/media/AudioRecord), [Android activity results](https://developer.android.com/training/basics/intents/result) and [Firebase Android App Check initialization](https://firebase.google.com/docs/app-check/android/play-integrity-provider). Local rule/configuration inspection does not prove live console enforcement or a deployed support process.

## Preservation checks

The [before inventory](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/before-hashes.json) and [after inventory](/home/joe/Downloads/EVIDDEX-App/docs/other-wiring-audit-2026-10-13/after-hashes.json) match across 210 files, including native/desktop sources, native assets, app configuration, signing key and both canonical APKs. This demonstrates that the audit did not edit those files. Native `git diff --check` passed. Pre-existing source/IDE/report changes remain in place.

There were no adb installs/resets, new emulator launches, cloud uploads, account changes, deployments or attempts to access existing user media. Reproduction databases and media were generated under isolated Robolectric contexts and each probe removed only its own disposable data.
