# EVIDDEX Production Readiness & Full-Feature Wiring Plan

This plan details the work required to promote **EVIDDEX**—a hybrid web PWA and native Android digital evidence recorder—into a fully wired, production-ready deployment. It removes development 503 blockers, synthetic billing gates, and insecure authentication shortcuts while connecting live Gemini AI analysis, Firebase cloud persistence, and native Android APK distribution.

---

## User Review & Critical Decisions

> [!IMPORTANT]
> The three product decisions below were confirmed during discovery and govern all changes in this rollout. Please review the production security and configuration notes before approving execution.

- **Confirmed Decision 1 — Open Access Without a Paywall**: All core capabilities (Video & Audio Recorder, Encrypted Vault, Cryptographic Ledger, Forensic Assistant, Live Transcription, Timeline, and Legal PDF/ZIP Reports) will be unlocked immediately without subscription gates, checkout flows, or billing portals.
- **Confirmed Decision 2 — Google Sign-In + Email & Password Authentication**: Anonymous quick-demo sign-ins and local account spoofing will be removed. Users will authenticate exclusively via Firebase **Google Sign-In** or **Email & Password** (sign-in, registration, and password reset).
- **Confirmed Decision 3 — Production Android AI & APK Distribution**: The Android companion app will point its forensic AI analyst requests to the deployed production service URL (overridable in app settings) instead of an emulator localhost address, and a signed debug/companion APK will be built and served through the web download modal.

> [!NOTE]
> **Production Enablement Checklist**: Ensure both **Google** and **Email/Password** sign-in providers are enabled in the Firebase Console for project `gen-lang-client-0288644335`, and that the deployed web origin (`ais-pre-...run.app` and `ais-dev-...run.app`) is listed under Firebase Authorized Domains. Cloud AI routes rely on the server-side `GEMINI_API_KEY` environment variable and never expose keys to the browser or APK.

---

## 1. Overview & Core Concept

- **What It Does**: EVIDDEX captures tamper-evident audio, video, and call documentation with SHA-256 Merkle hash chaining, encrypted local storage, real-time bilingual speech transcription, AI-assisted incident analysis, court-ready PDF/ZIP export, and optional encrypted cloud vault backup.
- **Target Audience**: Civilians, field reporters, legal advocates, and investigators needing reliable, verifiable chain-of-custody documentation across both mobile browsers/PWAs and an Android companion device with stealth/background recording support.
- **Key Value**: Replacing disabled service gates and hardcoded fallback strings with end-to-end live integrations ensures every button across both platforms performs real cryptographic, AI, and cloud-sync work in production.

---

## 2. User Experience & Visual Design

### Key User Flows
1. **Immediate Console Access**: Opening the web app lands directly on the **Home Console** with two 3D-flipping capture launch cards (Video Witness & Audio Covert) and live top navigation (`Home`, `Recorder`, `Vault`, `Ledger`, `Assistant`, `Settings`)—zero subscription banners or paywall lockouts.
2. **Evidence Capture & Live Transcription**: Starting a recording captures timestamped media chunks, hashes each frame/segment into the Merkle ledger, and streams live audio chunks to the transcription endpoint for real-time speech logs.
3. **Authentication & Cloud Sync**: Clicking Sign In opens a streamlined modal supporting **Google Sign-In** (popup with redirect fallback) and **Email & Password** (sign-in, sign-up, and password reset). Unauthenticated sessions remain safely offline in encrypted local IndexedDB; authenticated users unlock personal Firestore vault sync and cloud backup/restore.
4. **Forensic Assistant & Legal Reporting**: Users open the **Forensic Assistant** drawer or view any Vault item to chat with Gemini about evidence timelines, auto-generate structured incident reports, or compile court-ready legal PDFs.
5. **Android Companion Setup & Download**: Opening the **Install Android App** modal fetches live APK version/SHA-256 metadata and downloads the built companion APK; inside the Android app, Settings exposes a clean connection selector defaulting to the deployed backend URL with accurate Cloud AI status copy.

### Visual Identity & Theme
- **Aesthetic Direction**: High-trust forensic instrumentation—dark obsidian surfaces paired with crisp emerald verification accents, crimson recording alerts, and subtle glassmorphism without visual clutter.
- **Color Palette & Mood**: Deep slate/neutral dark canvas (`--color-slate-950: #0a0a0a`, `#020617` base), obsidian card panels (`#0b111e`, `--color-slate-900: #171717`), emerald verification highlights (`--color-emerald-verified: #059669`, `--color-cyber-cyan: #34d399`), amber warnings (`--color-amber-alert: #f59e0b`), and crimson tamper/recording indicators (`--color-crimson-tamper: #f43f5e`).
- **Typography & Hierarchy**: Geometric UI headings and controls in **Plus Jakarta Sans** paired with **JetBrains Mono** for SHA-256 hashes, timestamps, Merkle roots, and telemetry metrics. Navigation buttons and header controls enforce `whitespace-nowrap shrink-0` to prevent wrapping or crowding on smaller viewports.
- **Component Styling & Layout**: Dense, scannable console cards, fixed top header bar with live network/sync/auth status, and responsive bottom/tab navigation on mobile viewports. All deprecated billing cards, synthetic demo badges, and stale "Cloud AI disabled" notices are removed cleanly.

### Interactive Feedback & Motion
- **Live States**: Real-time audio waveform feedback, blinking crimson capture indicators, and smooth 3D card hover transitions on the Home Console.
- **Error & Empty States**: Explicit, actionable error banners when AI routes lack server configuration or encounter network failures—never masking failures behind fabricated "offline AI" responses—alongside clear empty-vault guidance.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Remove Service Blockers & Eliminate Fabricated AI Fallbacks**
  - *Chosen Approach*: Remove the server middleware returning HTTP 503 on AI endpoints, remove subscription/Stripe payment endpoints, and propagate real HTTP errors if Gemini or server credentials fail.
  - *Why*: Silently returning synthetic "offline" reports or fake chat answers misleads investigators who depend on real forensic analysis and hides deployment misconfigurations.
  - *Alternatives Considered*: Keeping keyword-matching offline fallbacks; rejected because forensic documentation should clearly indicate when cloud AI is unreachable rather than fabricating legal summaries.

- **Decision 2 — Modern Gemini Model Aliases & Server-Only API Key**
  - *Chosen Approach*: Upgrade the Gemini SDK and route transcription through `gemini-3.5-transcribe`, fast voice commands through `gemini-3.1-flash-lite`, and forensic reasoning/incident/legal reports through `gemini-4-hydrogen` via the Express backend proxy.
  - *Why*: Earlier `1.5-flash` aliases are deprecated/unsupported and risk 404 failures, while server-side routing keeps `GEMINI_API_KEY` completely isolated from browser bundles and Android packages.
  - *Alternatives Considered*: Calling Gemini directly from client bundles; rejected due to API key exposure risks.

- **Decision 3 — Strict Firebase Auth Without Master Bypass or Anonymous Spoofing**
  - *Chosen Approach*: Remove the hardcoded master bootstrap account, `localStorage` identity spoofing, and anonymous demo login; guard Firestore access behind verified Firebase UIDs while allowing local-only offline capture for signed-out users.
  - *Why*: Anonymous accounts and spoofed local profiles violate chain-of-custody integrity, fail non-anonymous vault checks, and create security vulnerabilities in production.
  - *Alternatives Considered*: Retaining anonymous login for frictionless onboarding; rejected per confirmed preference for Google Sign-In plus Email/Password authentication.

- **Decision 4 — Production-Targeted Android AI & Automated APK Distribution**
  - *Chosen Approach*: Build the Android web bundle and native APK during deployment prep, configure the Android forensic AI client to use the configured backend URL defaulting to the deployed production origin, and allow the download endpoints to locate and checksum-verify the built APK cleanly in both development and production.
  - *Why*: Hardcoding `10.0.2.2:3000` only works inside a local Android emulator and breaks real devices; shipping a live built APK ensures the in-app download modal works immediately after launch.
  - *Alternatives Considered*: Requiring manual environment variables for every APK rebuild; rejected in favor of automatic artifact discovery with environment variable override support.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

### System Architecture & Data Flow

```text
┌────────────────────────────────────────────────────────────────────────────┐
│                             CLIENT PLATFORMS                               │
│                                                                            │
│  ┌──────────────────────────────────┐  ┌────────────────────────────────┐  │
│  │       EVIDDEX Web / PWA          │  │   EVIDDEX Android Companion    │  │
│  │  • Capture, Vault & Merkle Log   │  │  • Foreground Audio/Video/Call │  │
│  │  • Forensic Assistant & Reports  │  │  • On-Device Whisper + Stealth │  │
│  │  • Google + Email/Pass Auth UI   │  │  • Configured Server URL       │  │
│  └───────────────┬──────────────────┘  └───────────────┬────────────────┘  │
└──────────────────┼─────────────────────────────────────┼───────────────────┘
                   │ HTTPS / Bearer ID Token             │ HTTPS (Deployed URL)
                   ▼                                     ▼
┌────────────────────────────────────────────────────────────────────────────┐
│                       NODE / EXPRESS API & STATIC HOST                     │
│                                                                            │
│  • Serves Built Web SPA & PWA Manifest / Service Worker                    │
│  • AI Proxy Routes: /api/transcribe, /api/chat,                            │
│                     /api/incident-report, /api/evidence/generate-legal-report│
│  • Distribution:    /api/download/apk, /api/download/apk/metadata (SHA256) │
└──────────────────┬─────────────────────────────────────┬───────────────────┘
                   │ Server GEMINI_API_KEY               │ Verified Firebase SDK
                   ▼                                     ▼
┌─────────────────────────────────────┐ ┌────────────────────────────────────┐
│          GOOGLE GEMINI API          │ │         FIREBASE CLOUD             │
│                                     │ │                                    │
│  • gemini-3.5-transcribe (Audio)    │ │  • Auth (Google + Email/Password)  │
│  • gemini-3.1-flash-lite (Voice UI) │ │  • Firestore (Named Evidence DB)   │
│  • gemini-4-hydrogen (Chat/Reports) │ │  • Cloud Storage (Encrypted Blobs) │
└─────────────────────────────────────┘ └────────────────────────────────────┘
```

### Data Model & State
- **User & Vault Profile**: Keyed strictly by verified Firebase `uid` (with no anonymous or fallback `'local-officer'` cloud writes), holding display name, email, active sync status, and device registry metadata.
- **Evidence Sessions & Chunks**: Cryptographically linked records storing media type, start/end timestamps, SHA-256 chunk hashes, Merkle root seal, GPS/telemetry snapshots, and speech transcripts—stored locally in encrypted IndexedDB / Room+SQLCipher and optionally mirrored to Firestore & Cloud Storage.
- **Configuration & Connection State**: Runtime server connection preferences on Android (defaulting to the deployed Cloud Run URL and customizable via Settings) plus server-side APK artifact metadata (version, size, and SHA-256 digest).

### Interactive Component & State Mapping
- **Navigation & Workspace Shell**: Renders all five core workspaces unconditionally once initialized; removes subscription state polling, cancellation dialogs, and locked-tab overlays.
- **Authentication Modal**: Validates email format and password length inline, manages loading/error states per provider (Google popup/redirect, Email sign-in, Email registration, password reset), and triggers cloud vault sync upon valid sign-in.
- **Forensic Assistant & Evidence Detail Panels**: Streams user queries, transcript context, and incident metadata to backend Gemini endpoints; renders loading indicators, structured markdown/timeline output, or explicit retryable error alerts if the request fails.
- **Settings & Download Modals**: Displays clean security, stealth, and Android endpoint controls without billing sections; fetches live APK availability and checksum verification state before initiating download.

### Key Sequences & Integrations
- **AI Transcription & Analysis**: Captured audio blobs or evidence metadata flow to the Express proxy, which forwards multimodal or text payloads to `gemini-3.5-transcribe`, `gemini-3.1-flash-lite`, or `gemini-4-hydrogen` with server-side credentials and returns structured JSON/text responses.
- **Cloud Backup & Restore**: Signed-in users encrypt evidence archives client-side before uploading payloads to Firebase Storage and recording sealed manifests in the named Firestore database (`ai-studio-eviddexandroidap-...`), enforced by owner-only security rules.
- **Android Build & Distribution**: Web assets bundle cleanly for both web hosting and Android assets, followed by compiling the Android APK and exposing its download stream and SHA-256 verification digest through the Express distribution endpoints.
