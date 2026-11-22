# Video, bilingual speech and cloud verification

Verified October 10, 2026 in the native EVIDDEX-App, using JDK 21 and an isolated Android 15/API 35 emulator. The installed app is the same APK linked below. Physical-phone speech capture remains unverified.

| Check | Result |
| --- | --- |
| App/test APK builds | Passed |
| JVM tests | 45 passed, 0 failures, 0 skipped |
| Android lint | 0 errors/fatal issues; 64 warnings |
| Core Android checks | 10 passed, 0 failures; 1 optional microphone-injection check skipped in the final core run |
| Audio-only permissions | 2 additional checks passed with camera and location permissions revoked before starting instrumentation |
| APK signature | Verified, APK Signature Scheme v2 |
| Real cloud integration | Automatic upload, server index, download, byte/hash/transcript comparison and access-denial checks passed |
| Optional virtual microphone injection | Failed in two separate attempts; full input speech did not reach the captured MP4. Excluded from the passing count. |

## Observed recording and integrity behavior

Actual CameraX capture produced an MP4 with native microphone audio and decodable video frames. The emulator selected H.264 at 1280×720 and narrowband 8 kHz audio; codecs and profiles can differ on phones. Both the on-screen control and the background notification Stop & Seal finalized and verified the file. Repeated notification stops added only one seal. Native MediaPlayer playback advanced and displayed captured frames in the Vault; the screenshot below was visually inspected after playback started.

Changing a captured media byte failed integrity verification, and restoring it passed again. Changing transcript text or speaker labels also failed verification. Sealing waits for stored-media decoding and the final transcript before committing the version-2 metadata hash.

The native decoder/transcriber processed human recordings in AAC MP4 fixtures and progressive 44.1 kHz WAV chunks. The bilingual MP4 fixture used 8 kHz audio. The saved transcript detected English → Spanish → English and assigned Speaker 1 → Speaker 2 → Speaker 1. The English two-reader fixture also retained A → B → A attribution. Timestamp assertions keep speech within recording duration; each complete transcript was included in its seal. The fixtures exercise real Android decoding and Vosk recognition but supply prerecorded files through a test capture factory; they do not establish physical microphone quality.

## Actual cloud round trip

The integration test signed into a disposable permanent Firebase account in the desktop app's project. The local seal automatically scheduled WorkManager backup. The test waited for success, fetched the named Firestore database's server document, downloaded the authenticated Storage ZIP, and compared package SHA-256, original MP4 bytes, complete transcript.txt, manifest transcript, media type and seal hash. A retry recognized the existing immutable package. Client overwrite and unauthenticated download attempts were denied. Tampered local evidence was blocked from upload.

The full recording/transcript package is stored privately in Firebase Storage; Firestore holds its index and a transcript preview. Uploading begins after local Stop & Seal. Streaming an unfinished video to cloud during capture is not implemented. Sign-in and connectivity failures leave local evidence intact and queue retries. Long videos, slow/interrupted uploads and phone-specific background behavior have not been validated.

The new bucket and owner-only Storage rules remain configured for the app. Existing Firestore rules were inspected live and preserved. Disposable verification objects, indices and the temporary account were removed after testing; see [cleanup evidence](cloud-cleanup.txt).

## Virtual microphone and validation limits

An additional opt-in test attempted to stream the attributed bilingual WAV through the emulator SDK's gRPC virtual microphone during actual CameraX capture. The stream ran for about 34 seconds, but the resulting MP4 contained only a short opening phrase followed by silence. Host FFmpeg decoding confirmed that loss was already present in the stored media, before the app's speech recognizer. A paced retry on a clean emulator startup also failed. These attempts do not verify sustained microphone-to-transcript behavior, and the cause of the injection loss has not been fully isolated. They are retained as [attempt](instrumentation-microphone-attempt.txt), [retry](instrumentation-microphone-retry.txt), [incomplete transcript](incomplete-camera-microphone-speech-result.txt), and [incomplete captured video](incomplete-camera-microphone.mp4).

Physical-phone English/Spanish microphone capture, speaker accuracy, overlapping speech, noise, long recordings, interruptions, GPS accuracy and native Google-only sign-in remain unverified or unimplemented. Language selection and speaker grouping are acoustic/model estimates, not guaranteed identities or exact transcription. The original media remains the reference. Local files are not encrypted, and local hashes/cloud backup do not provide an independent timestamp or external custody certification.

## Artifacts

- [Final app build and JVM tests](build.txt)
- [Final Android test APK build/lint](test-build.txt)
- [JVM totals](unit-results.txt), [lint totals](lint-results.txt)
- [Passing core instrumentation](instrumentation.txt): 148.425 seconds; runner reports 11 registered tests, with 10 successful results and 1 assumption skip
- [Passing audio-permission checks](audio-permissions.txt): 18.647 seconds
- [Audio run permission state](audio-permission-state.txt): microphone granted; camera and both location permissions denied
- [English/Spanish transcript](bilingual-result.txt), [English two-speaker MP4 transcript](speech-result.txt), [progressive WAV transcript](wav-speech-result.txt)
- [Cloud round-trip result](cloud-result.txt), [provisioning](cloud-provision.txt)
- [APK signature](apk-signature.txt), [APK SHA-256](apk-sha256.txt)

APK: `/home/joe/Downloads/EVIDDEX-App/app/build/outputs/apk/debug/app-debug.apk`

SHA-256: `cc70fd01fce72da2ba1e334d13d9f5fc829850999aef26da013e5eefad093113`

![Native camera capture](video-recording.png)

![Native video playback](video-playback.png)

## Reproduction

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=/home/joe/1Deep/Android/Sdk ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug --offline --no-daemon --no-configuration-cache --console=plain --max-workers=4
adb -s TEST_DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
adb -s TEST_DEVICE install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s TEST_DEVICE shell am instrument -w -r com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
```

Use an isolated device/emulator. Live cloud validation requires an externally provisioned disposable account and an app-private `files/cloud-test.json` containing its email/password/UID; without that file, the cloud integration check skips. Credentials are not included in the app, source, APK or this report. The optional virtual microphone test requires `-e microphoneInjection true` and the external `tools/inject_emulator_microphone.py` harness; it is not included in the passing core results. Its SDK endpoint must use local token authentication, and the host microphone stays disabled.

Earlier test setup issues are retained separately: revoking an already granted permission killed the instrumentation process, and a helper initially returned Boolean where JUnit requires Unit/void. The final test setup revokes permissions before the isolated audio run, and the helper signature is corrected. An emulator System UI startup hang affected an earlier playback screenshot; the final screenshot comes from a clean startup with rendered video.
