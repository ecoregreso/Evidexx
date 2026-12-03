# EVIDDEX — primary project

This folder is the primary EVIDDEX source. It contains the native Android application, the desktop/web companion, and the encrypted browser recorder brought together on October 19, 2026. Other EVIDDEX folders are reference copies; these build commands use this folder only.

## Android

Open this directory in Android Studio. The Gradle daemon requests JDK 25; the configured local SDK is `/home/joe/1Deep/Android/Sdk` with Android 36.1. Build with `./gradlew :app:assembleDebug` or `npm run android:build`. The output is `app/build/outputs/apk/debug/app-debug.apk`.

Install as an update (`adb install -r`), retaining the existing signing key and application ID `com.aistudio.eviddex.rkqvwz`. Do not uninstall or clear app data to update an existing installation: that removes local evidence and device-bound keys. Release signing still requires the owner's configured release key.

The native app retains its encrypted database/media, recording, transcription, recovery, V1/V2 seals, cloud imports/backup, verification observations, exports, call documentation, and Assistant behavior. Speech assets are checked before builds and cached speech assets are checked/repaired before loading. Call documentation has optional Android dialer-text suggestions; enabling that service is a user choice in Android settings. Suggestions never start capture or change saved evidence.

## Web and encrypted browser recorder

Use Node **24.12 or newer**, then `npm ci` and `npm run dev`. Open `http://localhost:3000` on the computer running the server. On a phone or another device, use an HTTPS address so recording and browser cryptography are available. `npm run build` builds both workspaces; `npm start` serves them with the Node server (`NODE_ENV=production` for the built assets).

- `/`: desktop companion, timelines, transcription tools, reports, local evidence, authenticated native-cloud reads and verified desktop backup.
- `/offline-vault/`: encrypted browser recorder with master/decoy PINs, durable media chunks, interrupted-session recovery, call documentation, content verification, and credential changes. The desktop navigation menu links to it; its banner links back.

The two browser databases retain their existing names and independent evidence/seal schemas: `VeriVaultDB` for the desktop companion and `eviddex_vault_db` for the encrypted recorder. Native Android evidence stays in the existing native stores. Consolidation does **not** automatically copy, reseal, or convert records between them. Browser records remain associated with the original browser profile and origin; moving to a different host or port does not move browser storage.

Cloud reads use the authenticated `/api/evidence/cloud-object` route on the Node server or Cloudflare Worker. The build does not enable unconfigured AI/billing providers or deploy cloud rules. The home screen offers Android APK downloads and iPhone Home Screen installation. A self-hosted production Node server can serve a local APK through `EVIDDEX_ANDROID_APK_PATH` and `EVIDDEX_ANDROID_APK_SHA256`.

## Cloudflare Worker

The Worker serves both web apps and the authenticated `/api/evidence/cloud-object` route. It streams private media, manifests, and evidence packages from Firebase Storage under the signed-in user's rules. The app writes live media and captions to Firebase Storage and publishes the snapshot index in Firestore. Phone capture and the emergency dialer run on the device.

Use Node 24.12 or newer and run `npm ci`. Run `npm run cloudflare:dev` to preview both web apps locally. Run `npm run cloudflare:check` to build and validate the Worker and static asset upload without deploying.

To publish from a Cloudflare account with Workers access, run `npx wrangler login` and `npm run cloudflare:deploy`. Add the deployed hostname in Firebase Authentication → Settings → Authorized domains for sign-in. Keep the existing web origin if you want browsers to retain access to their local IndexedDB evidence; a new hostname has separate local storage.

### OpenAI

Set `OPENAI_API_KEY` in the ignored `.env` for a Node server. For Cloudflare, set the same name as a Worker secret using `npx wrangler secret put OPENAI_API_KEY` on the deployed Worker. Local Worker development reads the ignored `.dev.vars` file. The Worker can call OpenAI directly. `OPENAI_CHAT_MODEL` optionally changes the text model from `gpt-6.2-sol`. Sign in to Eviddex to use cloud AI. The assistant and reports use submitted case details, and recorded-audio transcription uses `gpt-transcribe` for files up to 25 MB. Existing live captions come from the capture device or browser.

The Node server uses OpenAI when its key is set and can use a separately configured `GEMINI_API_KEY` otherwise. `EVIDDEX_NODE_ORIGIN` can point the Worker to an HTTPS Node server you control for the existing backend routes. Without an origin, APK downloads link to `eviddex-android.apk` from the latest public stable GitHub release of this repository when GitHub provides a SHA-256 digest. The evidence route works independently through Firebase.

## Verification and rollback material

`npm run lint` checks both web workspaces. `npm run test:web` runs the desktop/bridge and encrypted-recording regressions. `./gradlew :app:testDebugUnitTest :app:lintDebug` checks Android.

See [the consolidation report](docs/consolidation-2026-10-19/REPORT.md), [baseline hashes](docs/consolidation-2026-10-19/baseline-sha256.json), and [protected-source checks](docs/consolidation-2026-10-19/protected-source-verification.json). The local baseline source archive and previous debug APK are retained beside that report. The source archive contains local project configuration/signing material and is private rollback material; do not publish it. The handoff packager excludes signing keys, private configuration, recordings, and this rollback directory.

Debug/emulator verification does not establish physical-phone/OEM behavior, telephone-line audio, human recognition accuracy, or production release readiness.
# Evidexx
