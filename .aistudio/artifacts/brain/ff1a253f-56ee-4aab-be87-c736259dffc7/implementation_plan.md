# Automated Android APK Build & Distribution Pipeline

Automate the native Android APK compilation in GitHub Actions CI/CD so every push, pull request, or tagged release compiles and signs `eviddex-android.apk` with its cryptographic SHA-256 checksum, while upgrading the EVIDDEX backend and Download Modal to serve either a locally present APK or the latest GitHub Actions / GitHub Release APK build seamlessly.

### User Review & Critical Decisions

> [!IMPORTANT]
> You asked about the difference between **Publishing a signed APK via GitHub Actions** versus **Serving a pre-built APK from the `public/` directory**. Here is how they compare and why we combine both in a unified pipeline:
>
> 1. **GitHub Actions Automated Release (`Recommended Primary`)**:
>    - **How it works**: GitHub's cloud runner spins up Java 21 + the Android SDK, verifies the embedded Sherpa-ONNX speech recognition models, compiles the Kotlin/Compose Android app (`:app:assembleDebug` / `:app:assembleRelease`), signs the APK, computes its SHA-256 hash, and publishes `eviddex-android.apk` + `eviddex-android.apk.sha256` as a downloadable workflow artifact and GitHub Release asset.
>    - **Pros**: Zero manual local Android Studio builds required; every code change is automatically compiled and tested; avoids committing a large binary (~100 MB+) into Git history on every edit.
> 2. **Serving a Pre-Built APK from `public/eviddex-android.apk` (`Local Override / Self-Hosted`)**:
>    - **How it works**: If you drop a compiled `eviddex-android.apk` directly into the `public/` folder (or build locally via `npm run android:build` on a machine with Android Studio), the Node.js server streams that local file directly from `/api/download/apk` and calculates its live SHA-256 hash.
>    - **Pros**: Works completely offline or in air-gapped environments without external GitHub connectivity.
>
> **Unified Approach in This Plan**: We configure the GitHub Actions workflow to build, sign, and publish `eviddex-android.apk` automatically, **and** upgrade the Express server + Download Modal so it checks for a local APK first (`public/eviddex-android.apk`) and automatically falls back to fetching/linking the latest GitHub Release APK from `ecoregreso/EVIDDEX-Android-APK` when running in a cloud container where no local APK file is present.

- **Confirmed Decision 1 (CI/CD APK Automation)**: Upgrade the GitHub Actions Android workflow to compile, sign, checksum, and publish `eviddex-android.apk` as both a downloadable CI artifact and a GitHub Release asset.
- **Confirmed Decision 2 (Dual-Mode APK Distribution)**: Support direct local APK streaming (`public/eviddex-android.apk` or Gradle output) with automatic fallback to the latest GitHub Release / Actions artifact from `ecoregreso/EVIDDEX-Android-APK`, including one-command local sync (`npm run android:fetch-ci`) and an in-app CI build & checksum status inspector in the Download Modal.

---

### 1. Overview & Core Concept

- **What It Does**: Eliminates the manual Android Studio build bottleneck by automating native APK compilation in GitHub Actions, generating a verifiable SHA-256 integrity manifest, and wiring the web application's **Download & Install EVIDDEX** modal to display real-time APK availability, build origin (Local File vs. GitHub Release), SHA-256 checksum, and direct download actions.
- **Target Audience / Persona**: Field investigators, legal observers, and civilian custodians installing the standalone Android companion app alongside the web console.
- **Key Value**: Guarantees that an authentic, cryptographically verifiable Android `.apk` is always buildable in CI and downloadable from the web console without requiring a local Java/Android SDK inside the Node.js web container.

---

### 2. User Experience & Visual Design

- **Key User Flows**:
  1. **One-Click APK Download (Local or GitHub Release)**: The user opens **Install / APK** in the top navigation bar. The modal queries `/api/download/apk/metadata`, which inspects local disk candidates first and then checks the GitHub Releases API (`ecoregreso/EVIDDEX-Android-APK`) if no local binary is bundled.
  2. **Cryptographic Checksum & Provenance Verification**: The user views the APK filename, byte size, build source (`Local Signed Package` or `GitHub Release Package`), and SHA-256 digest with a one-click copy action.
  3. **CI/CD Build & Release Trigger Guide**: If neither a local file nor a published GitHub Release exists yet, the modal provides direct links to the repository's GitHub Actions workflow run and a copyable CLI command (`npm run android:build`) so the operator can trigger or sync the build immediately.
- **Visual Identity & Theme**:
  - *Aesthetic Direction*: High-trust forensic utility console matching EVIDDEX's dark tactical workspace (`#0a0a0a` canvas, `#171717` structural cards, `#10b981` emerald verification accents).
  - *Typography & Hierarchy*: `Plus Jakarta Sans` for UI controls and instructions; `JetBrains Mono` with `tabular-nums` for SHA-256 digests, byte sizes, version tags, and build timestamps.
  - *Component Styling & Layout*: Single-elevation dark cards with `1px` neutral borders (`border-neutral-800`), clear status indicators, and accessible single-line action buttons.
- **Interactive Feedback & Motion**:
  - Instant skeleton/loading state while checking local and remote release metadata, copy-confirmation feedback (`2000ms` reset) on SHA-256 checksums and CLI commands, and a manual refresh trigger to re-query APK build status.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1: Self-Contained Keystore & Signing in GitHub Actions + Local Build Script**
  - *Chosen Approach*: Update the local build script and GitHub Actions workflow so that if `debug.keystore` is not present on disk (since keystores are ignored by `.gitignore`), `keytool` automatically generates a deterministic debug signing keystore (or decodes `ANDROID_KEYSTORE_BASE64` when provided in GitHub Secrets for production release signing) before invoking `./gradlew :app:assembleDebug`.
  - *Why*: Previously, `npm run android:build` failed immediately if `debug.keystore` was absent from a fresh checkout. Auto-provisioning the keystore when missing while honoring an existing `debug.keystore` or GitHub Secret keystore makes builds reproducible everywhere.
  - *Alternatives Considered*: Committing a binary keystore into Git (rejected for security best practices).
- **Decision 2: Hybrid Local-First + GitHub Release Fallback in Express Backend**
  - *Chosen Approach*: Enhance `/api/download/apk/metadata` and `/api/download/apk` in the Express server to serve local APK files first (`EVIDDEX_ANDROID_APK_PATH`, `public/eviddex-android.apk`, or `app/build/outputs/apk/...`), and if none exist locally, query the GitHub Releases endpoint for `ecoregreso/EVIDDEX-Android-APK` (cached with a short TTL) to provide the published release download URL and metadata.
  - *Why*: Cloud web containers (like AI Studio / Cloud Run) do not bundle the 5 GB Android SDK toolchain, so they cannot run Gradle at runtime. Falling back to the GitHub Release asset ensures users can still download the compiled APK directly from the web app, while dropping `eviddex-android.apk` into `public/` overrides it for self-hosted deployments.

---

### 4. Technical Architecture & Data Strategy *(Technical Reference)*

- **Architecture & Component Diagram**:

```
┌───────────────────────────────────────────────────────────────────────────┐
│                   GitHub Actions CI/CD Pipeline                           │
│  ┌─────────────────────┐    ┌──────────────────────┐    ┌──────────────┐  │
│  │ Verify Speech ONNX  │───▶│ Gradle Assemble APK  │───▶│ SHA-256 Hash │  │
│  │ Models & Keystore   │    │ (:app:assembleDebug) │    │ & Artifacts  │  │
│  └─────────────────────┘    └──────────────────────┘    └──────┬───────┘  │
└────────────────────────────────────────────────────────────────┼──────────┘
                                                                 │ Publishes
                                                                 ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                Express Backend (/api/download/apk/*)                      │
│                                                                           │
│  1. Local Disk Candidates:                                                │
│     • $EVIDDEX_ANDROID_APK_PATH                                           │
│     • public/eviddex-android.apk                                          │
│     • app/build/outputs/apk/{release,debug}/*.apk                         │
│                                                                           │
│  2. Remote CI/Release Fallback (if local binary absent):                  │
│     • Queries GitHub Releases (ecoregreso/EVIDDEX-Android-APK)            │
│     • Returns release APK asset URL, size, version, & SHA-256 digest      │
└────────────────────────────────────┬──────────────────────────────────────┘
                                     │
                                     ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                  Web Client (DownloadModal & Home Console)                │
│  • Displays APK availability, source (Local vs GitHub Release), size,     │
│    and copyable SHA-256 checksum                                          │
│  • Streams APK from /api/download/apk or redirects to verified Release    │
│  • Provides 1-click refresh & CI workflow status link                     │
└───────────────────────────────────────────────────────────────────────────┘
```

- **Data Model & State**:
  - `ApkDistributionMetadata`:
    - `available: boolean`
    - `source: 'local' | 'github-release' | 'unavailable'`
    - `filename: string` (`eviddex-android.apk`)
    - `size: number` (bytes)
    - `sha256: string` (64-char hex digest or release tag digest)
    - `buildType: 'release' | 'debug' | 'promoted'`
    - `downloadUrl: string` (`/api/download/apk` or verified GitHub Release asset URL)
    - `repositoryUrl: string` (`https://github.com/ecoregreso/EVIDDEX-Android-APK`)
    - `actionsUrl: string` (`https://github.com/ecoregreso/EVIDDEX-Android-APK/actions`)
- **Interactive Component & State Mapping**:
  - **GitHub Actions Workflow (`android-verification.yml`)**:
    - Runs on `push`, `pull_request`, `workflow_dispatch`, and version tags (`v*`).
    - Decodes optional `ANDROID_KEYSTORE_BASE64` secret or generates `debug.keystore` via `keytool`.
    - Executes `:app:assembleDebug` alongside unit tests and lint checks, copies the resulting APK to `eviddex-android.apk`, generates `eviddex-android.apk.sha256`, uploads both as workflow artifacts (`eviddex-android-apk`), and attaches them to a GitHub Release when triggered via `workflow_dispatch` or a tag.
  - **Local Build & Sync Script (`scripts/build-android.mjs`)**:
    - Checks for `debug.keystore`; if missing and `keytool` is installed, generates it automatically so fresh clones can build immediately.
    - When Gradle completes, copies the built APK to `public/eviddex-android.apk` and writes `public/eviddex-android.apk.sha256` so the web server immediately serves the fresh build.
  - **Download Modal (`DownloadModal.tsx`)**:
    - Fetches `/api/download/apk/metadata` on open and via a manual **Refresh Build Status** button.
    - Renders the active APK package details, SHA-256 checksum copy button, direct download button, and a collapsible **CI/CD & Local Build Instructions** drawer linking directly to GitHub Actions and showing the exact terminal command to build or place `public/eviddex-android.apk`.
