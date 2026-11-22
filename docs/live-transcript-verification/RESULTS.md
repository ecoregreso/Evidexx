# Live transcript and evidence log verification — 2026-10-11

## Diagnosis and installed update

The active native Android app was `com.aistudio.eviddex.rkqvwz` on `emulator-5554`. Its host microphone input was disabled. Four records and fifteen readable media files existed; sampled recent video audio was effectively silent (approximately -77 dB mean). The recent records contained transcript headers without recognized speech. Disabled input explains the empty speech, while the old UI did not clearly distinguish saved media from speech entries.

Enabled host microphone input and installed the corrected debug APK with `adb install -r`. The app reopened successfully. After installation, all four original records retained identical transcript hashes and sealed status, and all fifteen original media files retained identical SHA-256 hashes and lengths. Host microphone input remained enabled. No original recording was removed or rewritten. Speech absent from the original silent audio cannot be recovered.

## Changes

- Process each five-second media segment without waiting for twenty seconds. Cache resampling filter phases to reduce conversion cost.
- Retain fifteen seconds of preceding audio for speaker continuity while emitting only new speech. Require sufficient voice samples before assigning a speaker label.
- Show the complete selectable script during capture and after sealing, with a UTF-8 `.txt` export.
- Display a low-input warning after sustained near-silence, and keep transcription errors visible.
- Observe stored incident, media, and bookmark changes while evidence details remain open.
- Add a searchable, filterable evidence timeline for speech, bookmarks, media saves, and sealing, with playback seeking.
- Show readable local file counts, sizes, duration, speech entries, languages, and cloud state. Distinguish active recording from an unsealed record needing review.

## Verified

Final build: `assembleDebug`, `assembleDebugAndroidTest`, `testDebugUnitTest`, and `lintDebug` succeeded. Unit tests: **53 passed, zero failures/errors/skips**. Lint: zero errors, 74 warnings.

Eight emulator checks passed on an isolated Android emulator:

| Check | Result / evidence |
|---|---|
| Five-second clip produces words before Stop or additional input | Passed; 1,334 ms after submitting the already-recorded clip (`first-segment.txt`) |
| Progressive phone-rate WAV, English–Spanish–English speaker continuity | Passed (`eviddex-script-speech-final.log`, `wav-speech-result.txt`) |
| English/Spanish recognition and overlapping speakers regression | Passed (`eviddex-script-speech-final.log`) |
| Audio capture → live stored script → Stop & Seal → export → tamper rejection | Passed; first saved words 7,113 ms after injection readiness (`audio-script-proof.txt`) |
| Video with audio → live stored script → Stop & Seal → export → tamper rejection | Passed; first saved words 5,601 ms after injection readiness (`video-script-proof.txt`) |
| Silent microphone warning, saved media, successful seal, no invented script | Passed (`eviddex-script-log-silence-final.log`) |
| Open evidence detail refreshes script/log and searches Spanish text | Passed (`eviddex-script-log-silence-final.log`) |
| Full bilingual Unicode script exports byte-for-byte as UTF-8 | Passed (`eviddex-script-export-final.log`) |

The audio/video checks use attributed human speech injected through the emulator microphone, actual AudioRecord/Camera capture, Room persistence, UI script assertions, on-screen Stop & Seal, ZIP script equality, and rejection of an altered stored transcript. They are not physical-phone tests. TXT export exercises the app's document-result handling; it does not drive the system file picker interactively.

Final APK: `app/build/outputs/apk/debug/app-debug.apk`.

SHA-256: `ef1dbe7437cf90314dbaae86f9d0f6015a97b619fe569076b67336e6c46c45b5`.

APK Signature Scheme v2 verification passed. `preservation.json` records aggregate user-data preservation checks without including private evidence content. Proof transcripts here come from test fixtures. Files containing `final` in their name, the current audio/video proof files, and this report are the final results; earlier logs document development and regression diagnosis.

## Remaining validation boundaries

Live Firebase upload and desktop cloud access were not rerun in this pass; existing cloud serialization and seal formats are unchanged. No physical-phone or live human host-microphone acceptance test was performed. Speech recognition, language estimates, and speaker clustering can still be inaccurate; one short video fragment was mislabeled Portuguese. Speaker numbers are acoustic estimates, not identities. Five-second processing is progressive transcription, not word-by-word instantaneous recognition.

The Android emulator resets host microphone input to disabled when restarted. Before a new recording, enable **Extended Controls → Microphone → Virtual microphone uses host audio input**. See [Android emulator audio behavior](https://developer.android.com/studio/releases/emulator#improvements-for-host-audio-behavior) and [extended controls](https://developer.android.com/studio/run/emulator-extended-controls).
