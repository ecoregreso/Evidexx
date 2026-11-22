# Verification checks — twelve finding repair

- Full JVM suite: 153 tests in 20 suites, zero failures/errors/skips; final result recorded in `verification-summary.json` and `junit-results`.
- Android lint: zero errors; warning count is retained in `lint-results-debug.xml`.
- Desktop: TypeScript check and production/PWA build; five bridge tests; three PIN/lease/WebAuthn proof tests.
- Security UI: isolated custom-PIN preservation and alias rejection; lock-gated settings/cloud/bulk sync; delayed PDF denial; expired PIN proof; real video playback stopped by the app lock. Supplemental security evidence is stored through Codex Security artifact storage.
- Upgrade: original APK → repaired APK with `adb install -r`, same signer; V1, V2 and unsealed fixtures preserve media, transcript, canonical metadata and original seal/block identity.
- Device UI/storage: SQLCipher migration and AES-GCM preservation/tamper checks; real Documents picker across Activity recreation/relock; serialized controller recovery; persistent Needs review results; assistant update/selection isolation.
- Capture: real emulator camera/audio with on-screen and background Stop. Raw outcome receipts distinguish initial seal from pending speech and explicit retry.
- Cloud: real camera media reached Firebase while recording remained active; final sealed package matched local bytes. Separate pending-speech backup/recovery fixture passed. Two independent block-1 imports plus a pending snapshot coexist with nonempty local data, without renumbering/replacing it.
- Bilingual recognition: known recorded H.264/AAC video produced English/Spanish text, Speaker 1 → Speaker 2 → Speaker 1 estimates, full local/cloud script and a verified package. Initial Stop was pending; explicit retry completed. Desktop downloaded, verified and decoded the same video.

All destructive negative controls used disposable data. Live speech/call routing on a physical phone and hardware-key UI remain unverified. Root-source freeze, delivered/installed APK hashes, preserved signing key and unchanged model/assets are reconciled in the summary. Earlier diagnostic probes and skipped tests are not counted as remediation passes.

## Failures found and corrected during verification

- Two transcript-export controllers could open the same destination concurrently and truncate it. The shared operation lock passed both serialized recovery and the real Documents-picker/recreation check.
- The installed bookmark was accepted but had not committed inside the old five-second test wait. The UI's saved count now advances after commit, and the test checks the persisted exact note before Stop; its wait allows emulator storage contention. The tap timestamp is still captured before queuing.
- Multi-segment saved-media preparation could exceed the inherited five-second capture-start deadline and fail a deliberate retry. Recovery preparation now has a separate bounded 180-second deadline. Normal recording startup/Stop/drain deadlines are unchanged. Unit controls cover a successful slow preparation and deadline expiration with original bytes/script retained.
- The new slow-preparation unit fixture initially swapped `totalChunks` and `totalSizeBytes`. The malformed fixture correctly failed integrity; the field order was corrected and all 153 tests rerun successfully.
- Missing emulator credential provisioning initially caused cloud tests to be skipped. Credentials were provisioned privately using the app UID; raw instrumentation start/end codes were inspected so skipped tests were excluded and genuine live cloud passes counted.
- A desktop diagnostic imported a second Vite module instance and therefore called a different vault session. Verification was repeated using the application's real lock control and its actual loaded session module. Browser playback pauses and stale results are rejected by that session.
