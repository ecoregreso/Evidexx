# Release and preservation operations

This is a development build pending device qualification and release sign-off. Build success alone is not a public-release decision.

## Existing evidence

Update with the same package ID and signing certificate. Use an in-place install (`adb -s SERIAL install -r APK`) or Android Studio Run. Never uninstall, clear app data, regenerate an existing signing key, or restore an older backup over newer recordings to resolve an install failure.

On first launch after this update, storage migration verifies the existing database contents and encrypts media without changing the original media hashes, transcripts or seals. It stops with an explicit error if migration cannot complete. Allow sufficient free space for the original database and migration copy. Existing legacy fixtures are preserved along with user evidence; the production app no longer creates fixtures.

The encryption key is device-bound. Files copied out of an encrypted installation cannot be decrypted on another device without that key. Verify a portable ZIP export or a complete cloud backup before replacing, resetting or uninstalling a device. Android OS backup of evidence and credentials is disabled deliberately.

Choose a new 6–12 digit PIN if prompted. A deliberately configured old PIN is accepted for upgrade, then must be changed. There is no default unlock code. Losing access to the phone's encryption key is not recoverable through the PIN alone.

Cloud restore is available in Settings only for an empty native vault. It requires the same permanent account and a complete, sealed native ledger. It refuses to overwrite or combine an existing local ledger. Unfinished cloud captures and unsupported legacy packages are not silently treated as sealed evidence.

## Capture and support

Recording continues in its foreground service while the UI locks. Stop & Seal waits for captured segments and transcript processing. If storage, capture or speech processing fails, completed media remains available for explicit recovery; the app does not claim a successful seal. Recovery retains incomplete trailing files separately and documents gaps.

Speech and speaker labels are machine estimates. The local seal establishes internal consistency of the retained package, not participant identity, independent capture time, complete real-world coverage, or legal admissibility. Cloud copies are readable by the provider and authorized project administrators.

Support and cloud/account deletion requests: **ecoregreso@gmail.com**. Settings opens an email draft containing the account identifier. Opening or sending the draft is not deletion. Support must verify control of the account, confirm the requested scope, delete the owner's cloud objects and Firestore records using an authorized administrative process, revoke/delete the Auth account, and confirm completion. Local recordings must remain untouched unless their owner separately requests removal. Never request evidence content solely to establish account ownership.

Publish an accessible privacy/deletion-request page and complete the operational deletion process before store submission. This repository does not establish that those external requirements have been completed.

## Verification and delivery

- Run `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, and the selected instrumentation tests on a disposable device.
- Run the Firebase rule tests against emulators, then verify owner access and denied unauthenticated/other-owner access against the intended deployed database and bucket.
- Verify a downloaded evidence ZIP independently with `node tools/verify-evidence.mjs /absolute/path/package.zip`. Keep an independently retained trusted copy of its digest when transferring evidence. A digest generated alongside an untrusted replacement is not a trust anchor.
- Preserve the controlled release signing key outside source control. Configure the release signing environment documented in `app/build.gradle.kts`; do not use a newly generated key to replace an installed build.
- Build and validate a signed release AAB/APK, inspect all bundled native ELF and ZIP alignment, and test on a real 16 KB page-size Android environment. Aligned libraries alone are not device validation.
- For GitHub distribution, configure repository Actions secrets `ANDROID_RELEASE_KEYSTORE_BASE64`, `ANDROID_RELEASE_STORE_PASSWORD`, and `ANDROID_RELEASE_KEY_PASSWORD` using the existing release key and its `upload` alias. Publish a version tag or run **Android verification** on `main` with **Publish the owner-signed APK to GitHub Releases** enabled. The release job verifies the signed APK and publishes it with its SHA-256 checksum. The Cloudflare download panel uses that public release.
- For a self-hosted desktop server, supply the validated APK and checksum through `EVIDDEX_ANDROID_APK_PATH` and `EVIDDEX_ANDROID_APK_SHA256`.

## Remaining release gates

Physical-device testing must cover long recordings, calls and audio-route changes, screen lock, background restrictions, process death/reboot, permission revocation, low storage, thermal pressure, A/V continuity and failed/interrupted uploads. Measure English/Spanish word accuracy, speaker error and caption latency across accents, noise, overlap and low/mid/high-tier phones. Set and publish supported-device limits from those measurements.

Also required: controlled release signing and store declarations; public privacy and deletion instructions with a functioning support procedure; release-configured Firebase App Check and Google sign-in certificates; privacy-preserving crash/ANR and backup-failure reporting; operational cost/error alerts; independent signing/timestamp/custody infrastructure if stronger provenance is promised; and TalkBack, large-font and Spanish interface acceptance testing. No raw recording, transcript or credential should be placed in diagnostic telemetry by default.
