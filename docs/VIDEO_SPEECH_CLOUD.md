# Video, bilingual speech and cloud evidence

Camera2 and MediaCodec capture continuous H.264 video and AAC microphone audio. One AudioRecord microphone feeds the recording; transcription decodes that saved audio rather than opening a competing microphone. The encoder continues across independently playable MP4 segments cut on keyframes, approximately every five seconds. Completed segments are synced to disk, indexed and queued for cloud saving while capture continues. Permission, encoder, missing-track and finalization failures prevent a verified seal.

Stop & Seal drains the encoders, saves the final segment, drains offline transcription, persists the full transcript, then commits and verifies the version-2 seal. Repeated stop requests share one finalization. The seal binds media bytes, transcript text, estimated speaker and language labels, bookmarks and captured metadata. Interrupted unsealed records offer **Retry transcription & seal**: it checks saved media before reconstructing the transcript and cannot replace an existing seal. An abrupt process/device failure can lose the last unfinished in-memory segment; completed segments remain recoverable.

## Local speech processing

The APK bundles multilingual Whisper base (int8), pyannote speaker segmentation and WeSpeaker embeddings through sherpa-onnx 1.12.14. English and Spanish are recognized automatically without network access or a provider key. Saved audio is downmixed and resampled to 16 kHz. New speech is processed every five seconds. Speaker analysis retains up to fifteen seconds of preceding audio, providing up to twenty seconds of conversational context without delaying the first captions; acoustic embeddings map local clusters to estimated session-wide Speaker 1, Speaker 2, etc. Detected overlapping turns are explicitly labeled. Fragments with fewer than 1.5 seconds of usable voice evidence remain Speaker unknown instead of creating unreliable new speaker identities. Whisper transcribes the detected turns in their original language and supplies an estimated language label. The recorder and detailed evidence record show the complete, selectable script from the local database, with timestamps, estimated speakers, and language labels. Each recognized line is saved while capture continues. Save script (.txt) exports a UTF-8 snapshot through Android’s document picker; the sealed evidence ZIP also contains transcript.txt. Audio conversion reuses rational filter phases so it does not recompute trigonometric filters for every sample.

Language, words, speaker count and overlap detection are estimates, not guarantees that all speech will be recognized correctly. Very short turns, noise, overlapping voices, code-switching and window boundaries can reduce accuracy. Speaker labels do not identify a person or occupation. Sealing may take additional time if processing falls behind capture; the original audio remains authoritative.

## Progressive cloud saving and desktop access

Settings accepts permanent email/password accounts and Google credentials using the desktop Firebase project and named Firestore database. Native Google sign-in also requires the installed build's signing certificate registered with Firebase. The debug certificate on this workstation is registered; a separately signed release needs its own certificate registration.

WorkManager queues each completed media segment and updates a detailed manifest containing the current transcript and bookmarks. The cloud index distinguishes **recording**, **needs recovery** and **sealed**. After sealing, a complete ZIP includes every media segment, the full readable transcript and the manifest/seal. Upload completion is shown only after Storage receipts and the Firestore index succeed.

Cloud saving is progressive rather than instantaneous: approximately five seconds of capture, network transfer and speech-processing latency precede each update. Offline recording remains on the device and uploads when connectivity returns. Upload session URIs and staged archives survive worker/process interruption; completed immutable objects are reused. Network errors retry with backoff; permanent account, permission or integrity errors show a blocked state. Evidence remains bound to its original cloud account.

The desktop **Vault → Android cloud evidence** lists these records for the same signed-in account, including records still being captured. **Open & verify** downloads the manifest and media, checks their hashes/chains and, for sealed records, transcript, bookmarks, metadata, Merkle root and seal hash. Verified downloads are cached locally for **Open desktop copy**, which checks the saved copy again. Video segments play in order; the complete transcript and ZIP download are available. Existing Android evidence is accessible independently of the desktop subscription gate.

Neither a local hash nor a cloud backup independently certifies the recording's contents, timestamp or chain of custody outside this system.

## Configuration and model provenance

- Firebase project: `gen-lang-client-0288644335`; Storage: `gen-lang-client-0288644335.firebasestorage.app` (US-WEST1).
- Firestore database: `ai-studio-verivaultsecuret-83948a40-dfe7-41d2-8fc6-fda3bb778d0a`.
- `cloud/storage.rules` permits owner-only reads and creation of hash-addressed segments, manifests and ZIP packages; client overwrite/deletion is denied. Existing Firestore owner restrictions remain in place.
- [Firebase resumable uploads](https://firebase.google.com/docs/storage/android/upload-files).
- [sherpa-onnx 1.12.14](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.12.14), Apache 2.0.
- [Whisper base models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models), OpenAI Whisper MIT license.
- [Pyannote segmentation models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-segmentation-models), MIT license.
- [WeSpeaker embeddings](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models), Apache 2.0.
- License copies and exact bundled SHA-256 hashes: `docs/licenses/`.

## Human validation fixtures

Fixtures are in the test APK only:

- LibriSpeech test-clean 61-70968-0000 and 61-70968-0004 (Paul-Gabriel Wiener), 6930-75918-0001 (Nolan Fout). [LibriSpeech](https://www.openslr.org/12), Vassil Panayotov, 2014, CC BY 4.0. Resampled and concatenated with pauses; generated test video and AAC added for MP4 variants.
- Spanish: 15.64–34.48 seconds of `quijote_vol2_19_cervantes_64kb.mp3`, [LibriVox Don Quijote volume 2](https://archive.org/details/don_quijote_2_1001_librivox), Miguel de Cervantes, volunteer narration/public domain. Mixed fixture: English–Spanish–English; audio-only fixtures use progressive 44.1 kHz WAV chunks.

Current test results are kept separately from previous-pass results under `docs/live-verification/`.

The `language-switch-overlap.wav` regression fixture joins the same attributed English and Spanish narrators without an inserted pause, followed by an artificial mixture of both voices. It checks language switching and explicit overlap labeling; it is not a physical microphone test.

The bilingual MP4 regression fixture uses 44.1 kHz/96 kbps mono AAC, matching video capture. An earlier 8 kHz narrowband version transcribed both languages but merged the narrators; low-bandwidth speaker discrimination is a known limitation, not a verified capability.


## Emulator microphone input and saved evidence

Android Emulator disables host microphone input by default, including after restarting. Enable **Extended Controls → Microphone → Virtual microphone uses host audio input**, or run `adb -s <your-emulator-serial> emu avd hostmicon`. See [Android Emulator audio documentation](https://developer.android.com/studio/releases/emulator#improvements-for-host-audio-behavior).

Eight seconds of very low input now shows a recording-screen warning. Silent input still produces saved media, but cannot produce a speech transcript. The evidence detail screen follows database updates, reports readable local segment counts and cloud backup separately, and presents a searchable chronological log of speech, bookmarks, saved media and the seal. Speech/bookmark/media entries seek the recording to their corresponding moment. The original transcript remains unchanged for integrity verification and export.
