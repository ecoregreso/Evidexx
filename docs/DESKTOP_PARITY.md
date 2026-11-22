# Desktop and native Android comparison

The reference is the React desktop app in the adjacent `eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)` project, particularly `Header.tsx`, the Home Console in `App.tsx`, `RecorderView.tsx`, `VaultView.tsx`, `LedgerView.tsx`, `SettingsView.tsx`, and the floating forensic assistant. The Android app remains native Jetpack Compose and retains its recorder and Room integrity implementation.

| Area | Native Android implementation |
| --- | --- |
| Branding | Desktop EVIDDEX logo, background, Plus Jakarta Sans and JetBrains Mono fonts; neutral black cards and emerald actions. Font licenses are included in APK assets. |
| Home Console | Video and audio entry cards, evidence workspace actions, local record/ledger counts. Audio starts the foreground recorder after microphone permission; video starts CameraX after camera and microphone permission. |
| Navigation | Desktop-style wordmark dropdown; inline Home/Recorder/Vault/Ledger tabs on wide displays. Quick audio, assistant, and calculator controls. |
| Recorder | Capture Console heading, incident title, camera preview, audio level/telemetry, offline speech log, bookmarks, Stop & Seal, then View in Vault. Recording survives switching screens through the native foreground service. Video speech is transcribed after Stop and before sealing; saved audio chunks support progressive transcription. English/Spanish language and acoustic speaker labels are estimates. |
| Vault | Search title, case, location, subject, transcript, and bookmark tags/notes; All/Video/Audio/Transcripts/Sealed filters; PIN session lock. Wider displays retain the list alongside record details. |
| Record detail | MP4 video/audio playback and sequential playback of all WAV chunks, seek/bookmark jumps, sensor/proof views, full transcript, per-record integrity verification and cloud backup status. Missing media is an error. |
| Export | PDF label reflects an actual local integrity check. ZIP export includes original MP4/WAV files, readable transcript.txt, detailed manifest, bookmarks, chunk hashes, and seal metadata. Each media file is hashed while exporting; changed/missing media aborts export and removes the incomplete ZIP. |
| Assistant | Header and floating access; mobile dialog with evidence selection, report protocols and questions. Without cloud AI, output is explicitly a local stored-facts summary and does not fabricate an AI interpretation. |
| Calculator | Existing native calculator and real/duress vault routing retained. Duress navigation does not expose the real Home Console, ledger, or assistant. |
| Settings | Shared design, masked PINs, disabled unimplemented biometric unlock; email/password Firebase account sign-in/create/sign-out and pending backup retry. |
| Cloud backup | Automatically queues after local sealing in the desktop Firebase project. Owner-only Storage ZIP includes all media, transcript and seal; the named Firestore database stores its index. Upload receipt and downloaded bytes are verified in cloud integration tests. |

Remaining desktop features requiring native/backend implementation include subscriptions, Google-only native sign-in, streaming cloud backup during recording, encrypted media storage, and connected biometric authentication. Cloud AI depends on configuration and its provider integration. A PIN session lock does not encrypt files. The stored local seal does not establish external custody or timestamp authority.

The seeded legacy examples remain unchanged and can fail the stricter integrity audit. Newly captured recordings are checked independently against their version-2 seals.

See [the current video, speech and cloud checks](video-verification/RESULTS.md) and [earlier layout checks and emulator screenshots](verification/RESULTS.md). Physical-phone validation remains separate.
