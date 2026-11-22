# Native Android style and workflow validation

This is the historical style-pass report. See [current video, bilingual speech and cloud verification](../video-verification/RESULTS.md) for the latest APK and implemented features.

Verified on October 10, 2026 against the updated native EVIDDEX-App debug build. The adjacent React desktop app supplied the branding, color, font, navigation, and workflow reference.

| Check | Result |
| --- | --- |
| Build and packaging | Passed; main and Android test APKs assembled |
| JVM tests | 39 passed, 0 failed, 0 skipped |
| Android 15 emulator tests | 5 passed; instrumentation duration 112.935 seconds |
| APK signature | apksigner verification passed; APK signature scheme v2 |
| Phone and wide layout | Visually inspected; wide viewport 1920×1200, density 200 |
| Export UI | ZIP and PDF buttons opened Android's share sheet with their generated files |

The Android tests exercise Home audio capture, a real native foreground recorder, an on-screen bookmark, on-screen Stop & Seal, notification Stop & Seal while backgrounded, repeated stop requests, final partial WAV preservation, per-record verification, sequential MediaPlayer playback across every chunk, pause/resume, bookmark seek, missing-media playback errors, failed integrity verification, and restoration of the removed test file. The ZIP's manifest and every exported media byte are compared with the stored recording. Navigation checks include the video availability dialog, transcript search, empty results, the transcript filter, incorrect and correct PIN unlock, legacy ledger tamper detection, settings, assistant open/close, and wide Vault list/details.

JVM coverage comprises 20 integrity cases, 9 finalization cases, 5 audio timeline cases, 1 Room migration case, and 4 existing example/Robolectric cases. The style pass preserves the recorder and crypto implementation from the preceding repair.

## Build and test evidence

- [Final app build and JVM run](build-final.txt)
- [Final Android test APK build](android-test-build-final.txt)
- [Passing instrumentation output](instrumentation.txt)
- [Unit result totals](unit-results.txt)
- [APK signature verification](apk-signature.txt)
- [APK SHA-256](apk-sha256.txt)

Final debug APK: `/home/joe/Downloads/EVIDDEX-App/app/build/outputs/apk/debug/app-debug.apk`

SHA-256: `12f8a76490b3b813065b9eaeb3709b77a386e5eaa1a125d13c2f290d510abd7d`

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 ANDROID_HOME=/home/joe/1Deep/Android/Sdk ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest --console=plain --no-daemon --no-configuration-cache --max-workers=4
adb -s emulator-5584 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5584 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5584 shell am instrument -w com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner
```

The emulator was dedicated to this verification. Earlier attempt logs are retained separately; they are not the passing result. Their test issues involved Compose's live animation clock, a lazy list with accumulated records, the default keyboard IME action, and waiting for a playback state to render. The final tests scroll before tapping and explicitly advance the clock during changing recording/playback UI. Audio capture and playback use native Android backends in real time.

## Screenshots

Phone Home, Vault, and wide Home screenshots were recaptured after Android's splash, keyboard, and resize animations settled. The files contain actual emulator pixels, without compositing or image editing.

![Wide Home Console](verification/home-tablet.png)

![Wide Vault and record details](verification/vault-tablet.png)

Phone screenshots: [Home](verification/home-phone.png), [Recorder](verification/recorder-phone.png), [Vault](verification/vault-phone.png), [Ledger](verification/ledger-phone.png), [Settings](verification/settings-phone.png), [Assistant](verification/assistant-phone.png), [verified new record](verification/verified-record-phone.png), [ZIP share sheet](verification/export-chooser-phone.png), [PDF share sheet](verification/pdf-chooser-phone.png).

## Validation boundaries

Physical phones, spoken-audio quality, transcript accuracy, GPS accuracy, and the cloud AI provider were not validated. Emulator recording validates the native capture/file/seal pipeline, rather than physical microphone quality. PDF export generation and chooser launch were checked; the PDF's visual layout was not reviewed. There is no complete native parity for video capture, cloud synchronization, authentication/subscriptions, encrypted media storage, or biometric unlock. The PIN lock protects the in-app Vault session and does not encrypt media. Local integrity checks do not establish external custody or independent timestamp authority. Seeded legacy examples can fail the stricter audit; new recordings pass their version-2 checks.
