# EVIDDEX R1 and R2 wiring audit checks

Date: October 12, 2026. These checks audit the existing implementation; no production repair was applied.

| Check | Fresh result and scope |
|---|---|
| Existing JVM suite | **72 tests, zero failures/errors/skips** in a separate run; build succeeded in 27 seconds. |
| Diagnostic probes | **3 probes passed their defect assertions**, reproducing the final-chunk transcription race and two unbounded Stop waits; build succeeded in 9 seconds. This is evidence of defects, not a fix. |
| Initial combined run | **75 tests, one failure**; build failed in 26 seconds. `VideoShutdownTest` encountered uncaught native SQLCipher application-startup errors before its test body. Retained separately. |
| Prior source identity | All 107 source hashes listed in the previous verification still match. |
| Canonical APK identity | Both current `app/build` APKs differ from the previously recorded hashes. Their replacement origin is unestablished; the old verified copies remain in temporary build storage. |
| Historical Android tests | Reviewed the previous eight passing results; **not rerun** in this audit. |
| Lint and APK assembly | Previous results reviewed; not rerun. This audit compiled production and test JVM sources through Gradle unit-test tasks. |
| Physical device, live microphone, cloud and desktop UI | No fresh runtime validation in this audit. Source and retained results were reviewed. |
| Evidence preservation | No app installation, device reset, evidence deletion, original-device inspection, cloud write or private-backup operation. No fresh installed-evidence checksum claim. |

## Reproduction commands

Working directory: `/home/joe/Downloads/EVIDDEX-App`. The local SDK and offline Gradle cache were reused. JDK 21 launches Gradle; the repository daemon criteria select JDK 25. The init script adds only the diagnostic test source set and sends generated outputs to `/tmp/eviddex-r1-r2-build`.

Separate baseline run:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I docs/r1-r2-wiring-audit-2026-10-12/probes.init.gradle \
  :app:testDebugUnitTest -PexcludeAuditProbes \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

Separate diagnostic run:

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew -I docs/r1-r2-wiring-audit-2026-10-12/probes.init.gradle \
  :app:testDebugUnitTest --tests com.example.R1R2WiringAuditProbeTest \
  --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
```

The first sandboxed Gradle attempt could not obtain its cache lock. The checks then ran with approved access to the existing local Gradle cache. No network dependency fetch was required.

The combined run used the same init script without a test filter, before the diagnostic class was isolated with `@Config(application = android.app.Application::class)`. Its failure must remain visible. The separate final runs do not establish that the combined suite is now clean; that exact combined configuration was not rerun.

## Diagnostic evidence

```text
LAST_CHUNK_RACE chunks=1 submitted=0 processed=0 state=COMPLETE sealed=true
AUDIO_STOP virtualElapsedMs=120000 stopCompleted=false captureCompleted=false
SPEECH_DRAIN budgetMs=100 additionalJournalDelayMs=500 stopCompleted=false finalizing=true unresolved=false
```

- The final-chunk probe runs the production engine against a real in-memory Room database, with fake capture and speech. A delegated DAO pauses delivery of an empty query result while the final chunk is committed through the normal callback. The engine then seals it with zero submitted chunks. Production `LedgerVerifier` returns `Valid`. Encryption and native codecs are outside this probe.
- The audio probe calls production `AudioChunkRecorder.stop()` with an injected unfinished job. It advances the coroutine scheduler by 120 seconds; no real microphone is opened. This proves the absent job deadline, not the frequency of physical capture hangs.
- The journal probe stalls the pending-attempt DAO update after ASR cancellation. The configured speech budget is 100 ms; another 500 ms does not finish Stop or produce an unresolved state. Releasing the DAO gate lets it finish unsealed/pending.
- The final diagnostic class uses a plain Robolectric application to avoid launching native SQLCipher in a host JVM. Temporary databases/files are confined to the diagnostic environment and cleaned by the probes.

## Retained artifacts

- [Full findings and corrections](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/REPORT.md)
- [Diagnostic source](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/probes/R1R2WiringAuditProbeTest.kt)
- [Gradle init script](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/probes.init.gradle)
- [Fresh baseline log](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/baseline-72-tests.log) and [JUnit results](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/baseline-junit)
- [Final diagnostic log](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/diagnostic-probes.log) and [JUnit result](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/diagnostic-junit/TEST-com.example.R1R2WiringAuditProbeTest.xml)
- [Initial combined failure log](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/combined-suite-first-run.log) and [JUnit results](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/combined-first-run-junit)
- [Counts, source identity and both APK hash sets](/home/joe/Downloads/EVIDDEX-App/docs/r1-r2-wiring-audit-2026-10-12/verification-summary.json)

## Historical coverage qualifications

Four previous emulator capture tests call `finishPendingTestTranscript()` before checking the seal. The helper may return to the activity and run recovery up to three times. The logs do not establish whether those tests sealed during the original Stop or after the helper retried. The MP4 transcription fixture uses 600-second budgets; production live Stop uses a 15-second speech budget. The cloud fixture uses an injected engine and transcript. The desktop check executes the verifier module rather than the full browser sign-in and playback journey.

These qualifications do not invalidate the eight passing scenarios. They limit the claims those scenarios support. Live physical-microphone transcription, OEM camera cleanup and long-running background recovery remain unqualified.
