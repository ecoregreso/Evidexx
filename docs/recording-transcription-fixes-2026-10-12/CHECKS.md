# Verified results — 2026-10-12

| Check | Result |
|---|---|
| JVM / Robolectric suite | **72 tests; 0 failures, 0 errors, 0 skipped** |
| Android lint | **0 errors; 90 warnings** |
| Debug application and test APKs | **Build successful** |
| Final disposable-device run | **8 tests passed; 165.336 seconds** |
| Cloud with injected ASR failure | Completed media and pending manifest uploaded; recovery produced a downloaded, hash-verified sealed package |
| Unchanged desktop verifier | Accepted the pending and sealed cloud manifests; rejected changed media and changed transcript |
| Foreground cleanup | No recorder service remained; final recording wake-lock acquisition was followed by release |
| Test cloud cleanup | Removed 72 disposable objects, 17 evidence indices, and the temporary account |

The final device run used Android API 35 / x86_64 on AVD `disposable`, serial `emulator-5586`. Test names and outcomes are retained in [device-tests.log](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/device-tests.log).

## Device coverage

1. Actual audio capture, on-screen Stop & Seal, and foreground-service removal.
2. Actual audio capture, duplicate notification Stop while backgrounded, final partial WAV retention, one seal and tamper rejection.
3. Actual camera video with automatic audio, duplicate Start protection, on-screen Stop & Seal, decodable frames, in-app playback and tamper rejection.
4. Actual camera video with automatic audio, duplicate Start protection and duplicate notification Stop while backgrounded, producing one seal.
5. Prerecorded MP4 speech: two estimated speaker identities, retained returning-speaker label, timestamp checks, sealed text and speaker-attribution tamper rejection.
6. Actual Vault retry-button wiring over a prerecorded English fixture: foreground replay continues after the activity goes to the background, persists recognized words, seals the original saved media and releases the service.
7. Prerecorded English/Spanish speech with an immediate language switch, distinct estimated voices and explicitly marked overlap.
8. An injected speech-initialization failure with disposable Firebase evidence: media is backed up while unsealed; replay publishes a compatible sealed package; downloaded media, script and hashes match.

The cloud test injects transcript text to isolate backup/finalization wiring. The other speech fixtures exercise the real offline models. Neither establishes live human speech through a physical microphone. The emulator's PulseAudio input driver failed initialization; live-microphone transcription and physical-phone behavior remain unverified.

The desktop check runs the actual existing `nativeEvidenceIntegrity.ts` module against the downloaded cloud package and pending manifest. It is a verifier-compatibility check; desktop browser sign-in and UI were not rerun. See [desktop-verification.json](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/desktop-verification.json).

## Commands and retained evidence

Build working directory: `/home/joe/Downloads/EVIDDEX-App`.

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
ANDROID_HOME=/home/joe/1Deep/Android/Sdk \
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug \
  :app:assembleDebugAndroidTest --offline --no-daemon \
  --no-configuration-cache --console=plain --max-workers=4
```

- [Build and JVM log](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/build-and-unit-tests.log)
- [JUnit results](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/junit-results)
- [Lint report](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/lint-results.xml)
- [Source/APK hashes and result counts](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/verification-summary.json)
- [Patch against the pre-change sources](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/changes.patch)
- [Unchanged seal/media/export contracts](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/seal-compatibility-source-check.json)
- [Fixture transcript showing languages and overlap](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/overlap-transcript-fixture.txt)
- [Capture/playback screenshots and downloaded test package](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/device-proof)
- [Cloud cleanup receipt](/home/joe/Downloads/EVIDDEX-App/docs/recording-transcription-fixes-2026-10-12/cloud-cleanup.log)

Earlier development runs exposed a test harness that waited for Compose idleness while its clock was manual, a test that assumed every video contained exactly one segment, and an overly short speech-fixture timeout during concurrent builds. Those were corrected. The longer fixture also led to a production regression test ensuring that a progressing recovery can exceed one segment's deadline, plus a pause control. The final results above are from the completed sources and the final installed APK.

The root disk initially had no free space. Generated build intermediates were moved to temporary storage to allow work to proceed. The final APKs and reports are retained at the normal project build paths. This did not move or modify application evidence or existing private backups.

Cleanup completed: the disposable emulator was stopped and its dedicated AVD directory removed. Temporary cloud credentials were removed. The canonical `app/build` directory is a normal directory again, containing the final APKs and reports; both APK hashes and all recorded source hashes were rechecked after restoration.
