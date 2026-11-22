# Live verification — 2026-10-11

This pass replaces the single-file video pipeline with continuous H.264/AAC capture and independently playable segments. Completed segments and the current detailed evidence manifest upload while recording. Stop drains recording and local speech processing before sealing and packaging. The desktop Vault now reads native records from the same Firebase account, verifies them and caches them for offline access.

## Corrections found during verification

- Replaced English-only speech processing with bundled multilingual Whisper, speaker segmentation and voice embeddings. Added explicit overlap labels and retained complete text in the sealed manifest and ZIP.
- Adjusted speaker thresholds and fixed session mapping that could collapse distinct local clusters into one speaker label. Distinct clusters in one window cannot map to the same session speaker, while a returning voice can keep its label.
- Removed cross-thread sharing of the mutable telemetry timestamp formatter, made state updates atomic and throttled the audio meter without dropping recorded samples. Lint caught an API-26-only first revision; the final implementation uses API-24-compatible thread-confined formatters. The initial log timestamp now comes from recording start rather than an empty/stale sensor snapshot.
- Requested keyframes by elapsed time so slower camera frame production still creates timely cloud segments.
- Added durable upload-session recovery, staged archive integrity checks, startup retry and original-account binding.
- Added interrupted-recording transcription/seal recovery with original-media verification; processing errors cannot produce a verified seal.
- Added explicit continuation when the desktop player loads its next segment; confirmed playback through all 14 segments offline.
- Added desktop native-evidence access, including accounts without a desktop subscription, and verification of cached copies before opening.
- Corrected the emulator microphone harness to use guest-consumption flow control. Experimental real-time injection dropped queued speech under emulator load; the corrected harness retains both languages in captured AAC.

## Completed checks

- Android JVM tests: 49 passed, no failures/errors/skips.
- Desktop type checking and production build passed.
- Resumable cloud upload: interruption after a persisted session, resume, downloaded SHA-256 and reuse without overwriting passed.
- Desktop transcript and media tampering were rejected. Restored cached video verified and played through with networking disabled.

- Native speech fixture tests passed: immediate English/Spanish switching and explicit overlapping-speaker labels (70.953 s); progressive 44.1 kHz speech retained speaker identity and timing (114.612 s).

- Camera2 plus virtual microphone capture passed (112.361 s): cloud segments and readable speech existed before Stop; English/Spanish and two returning speaker identities were retained; 14 segments sealed; edited media and transcript were rejected; sealed cloud package completed.
- Video regressions: 3 passed (56.651 s), covering on-screen stop, background notification stop sent twice, embedded microphone audio, actual playback and tamper detection, plus human speech decoded from MP4.
- Audio-only regressions: 2 passed (23.740 s) with camera and location permissions revoked. Both stop controls retained the final partial WAV, sealed once and stopped the foreground service.
- Desktop final camera record: complete bilingual transcript, media, bookmarks and seal verified. Downloaded ZIP contains all 14 unchanged media files and the matching full transcript. Offline playback reached segment 14 and ended normally.

The final APK also passed the complete camera/cloud test in 138.373 s, with 16 segments (incident `6380d57e-2bcc-4551-a5cb-7cd4d89cf944`). Desktop verified this record too; see `desktop-final-apk-record.json`. Upload cancellation/resume passed again in 13.086 s.

An additional legacy 8 kHz AAC fixture transcribed both languages but merged the speakers. Its failed assertion and original input are retained as `narrowband-regression-known-limitation.txt` and `narrowband-regression-input.mp4`. The main MP4 fixture was corrected to the app's actual 44.1 kHz/96 kbps capture format and now asserts that sample rate. Narrowband speaker discrimination remains unverified; the microphone recording, 44.1 kHz WAV and overlap fixtures retained multiple speakers.

The corrected capture-format MP4 test passed in 49.381 s. It checked automatic English/Spanish transcription, distinct Spanish speaker and returning English speaker, timestamp bounds, native integrity, automatic WorkManager backup, downloaded ZIP/media/transcript equality, package SHA-256, immutable-object reuse, denied overwrite, denied anonymous reads and refusal to upload edited transcript text. See `bilingual-cloud-instrumentation.txt` and `cloud-result.txt`.

In total, 49 JVM tests and 10 distinct targeted emulator tests passed for the requested capture workflow. The additional legacy narrowband fixture remains a documented limitation, rather than a passing speaker test.

## Scope and limitations

Testing uses an isolated Android 15 emulator, its Camera2 camera and virtual microphone carrying attributed human speech, plus the actual Firebase project and a disposable account. It does not establish physical-phone behavior. Desktop changes were built and exercised locally against live Firebase; no desktop website deployment was performed. Interactive Google sign-in has not been exercised; Android app/debug certificate and OAuth configuration are registered. A separately signed release needs its certificate registered.

Cloud saving is progressive: completed segments appear after approximately five seconds plus network time; transcript updates additionally depend on processing. Offline capture queues uploads. An abrupt process/device failure can lose the unfinished segment.

Transcription, language, speaker labels and overlap detection are estimates. A captured test misrecognized the proper noun “Don Quijote” while retaining other Spanish speech. Original recorded audio remains the source for review. Local integrity verification proves consistency with the stored seal, not independent truth or identity.

## Artifacts and reproduction

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`; v2 signature verified. Exact digest: `apk-sha256.txt`.
- Build: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=/home/joe/1Deep/Android/Sdk ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug --offline --no-daemon --no-configuration-cache`.
- Instrumentation classes: `LiveCloudCaptureTest`, `VideoEvidenceTest` (three regular methods), `RecorderServiceTest`, `BilingualCloudTest`, `SpeechLanguagesTest`, `CloudResumeTest`. Live cloud tests require a disposable permanent account in private app storage. Never put real credentials in the repository.
- The microphone harness is `tools/inject_emulator_microphone.py`; it uses only an isolated emulator and attributed prerecorded human speech. Start it before `LiveCloudCaptureTest` with `--proof-directory live-verification`; opt in using instrumentation argument `-e liveCloudCapture true`.
- Desktop: `npm run lint` and `npm run build` in the adjacent desktop project.

## Cleanup

Removed the disposable Firebase Auth account, its 317 Storage objects and 17 evidence index documents. Signed out of the desktop and confirmed its evidence list and detail cleared. Removed the browser's test credential profile and stopped the dedicated emulator, virtual-audio server and desktop test server. Existing accounts/data and the configured project, rules, CORS and Android registration were preserved.
