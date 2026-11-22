# Checks performed — October 11, 2026

Working directory: `/home/joe/Downloads/EVIDDEX-App`.

| Check | Result | Scope |
|---|---|---|
| Existing JVM suite, explicit rerun | 60 tests, 0 failures/errors/skips | In-memory/temporary Robolectric/JVM data; no installed app |
| Android lint | Completed; 0 errors, 88 warnings | Does not prove hardware, cloud operations or release readiness |
| Video timeout probe | Reproduced | A deliberately unfinished job remains active after production `stop()` times out and clears its job field; no real camera hang induced |
| Independent-device ledger probe | Reproduced | Both device records verify individually; same block number collides through production DAO insertion and full-ledger verification rejects missing coverage; no Firebase call |
| Export fixture probe | Reproduced | Production FileProvider rejects the cache-root URI used by the existing export instrumentation test |
| Real external document picker | Not run | Lifecycle risk remains source-traced and needs a disposable-device test |
| APK identity | Matches earlier artifact | SHA-256 `945cab23600c92acf898c20f2de45da534d1e66a1399d5b191087d4716b7c7ff`, 285,754,021 bytes; no new APK installation |
| Physical phone/live microphone/live cloud/desktop browser | Not run this pass | Prior results reviewed separately; no public release qualification inferred |

The three probe tests deliberately pass when the problematic state is reproduced. They are audit evidence, not passing remediation regressions.

## Commands and retained evidence

The successful baseline lint invocation was:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew :app:testDebugUnitTest :app:lintDebug --offline --no-daemon \
  --no-configuration-cache --console=plain --max-workers=4
```

That first invocation reused up-to-date JVM results. The subsequent explicit `:app:testDebugUnitTest --rerun` actually executed the existing 60 tests, completing successfully in 2m 8s. Its temporary init script initially registered a Java source directory; AGP's built-in Kotlin source set did not discover the three `.kt` probes. The core suite still ran. The corrected Kotlin registration was then used to run only the three probes, completing successfully in 2m 20s. No failed or undiscovered probe is presented as a pass.

To reproduce the isolated probes from retained files:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I docs/readiness-reassessment-2026-10-11/probes.init.gradle \
  :app:testDebugUnitTest --tests com.example.ReadinessAuditProbeTest \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The init script adds audit-only Kotlin sources for that invocation. Normal builds do not include these probes. Current Gradle daemon criteria request JDK 25 even though the launcher uses JDK 21.

Files beside this document:

- `unit-tests.log`: explicit 60-test rerun completion.
- `lint-checks.log`, `lint-summary.json`: completed lint and all reported warnings. Three alignment warnings refer to the excluded ONNX JNI library inside its input AAR; that library is absent from the APK.
- `targeted-probes.log`, `readiness-probes.xml`: three probe executions and their exact names/results.
- `ReadinessAuditProbeTest.kt`, `probes.init.gradle`: reproducible audit harness.
- `checks-summary.json`: compact result metadata.
- `source-sha256.json`, `desktop-source-sha256.json`: reviewed native/configuration and relevant desktop source fingerprints.

The first restricted Gradle launch failed only because the normal Gradle cache lock was read-only. An approved cache-access retry succeeded. No application source was changed to make these checks pass.

## Historical runtime evidence reviewed

The prior [production fixes report](/home/joe/.codex/state/plugins/codex-security/scans/EVIDDEX-App/artifacts-9e3033090f050041f3699bb3661ad839a128f94e50ad0bf0bcb78207515e2efe/artifacts/production-fixes/REPORT.md) and retained logs show preservation of 4 records/15 media files, selected audio/video sealing, encrypted migration, tamper rejection, prerecorded bilingual/speaker fixtures, desktop cloud playback and a complete single-ledger restore.

Its live microphone attempt failed because the isolated emulator supplied silent audio. Prerecorded fixture success is not a live-microphone or physical-device pass. This audit did not repeat those device/cloud tests or alter the preserved recordings.
