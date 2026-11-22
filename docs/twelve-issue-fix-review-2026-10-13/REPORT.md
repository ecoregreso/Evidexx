# EVIDDEX repair review October 13 2026

**All twelve finding groups are not fully resolved.** The previous completion statement was too broad. Current source review and fresh diagnostic checks found remaining defects in recovery provenance, imported-copy verification and repair, integrity feedback, and assistant cancellation. Two additional paths still make false claims about cloud backup or exported integrity.

The application sources, delivered APKs, original signing key and all 26 baseline assets/models are unchanged by this review. A fresh old-APK-to-current-APK update test preserved three synthetic V1, V2 and unsealed records. No physical phone, existing user browser profile or user-owned cloud evidence was modified. Negative controls altered only disposable diagnostic data.

## Defects requiring another repair

### 1 Recovery can lose the authentication of its retained original

**P1. Finding 3 remains incomplete. Reproduced using the production engine, Room and verifier.** Recovery first creates an original/derivative provenance entry. If an older transcription journal exists, replay prefers that journal's `sourceTranscript`, then copies only lines beginning `RECOVERY:` from the updated incident. The `RECOVERY_ARTIFACT_V1:` entry is omitted. Sealing replaces the incident transcript with the staged source and speech, so the entry disappears from the final seal.

The new diagnostic used the same zero-header PCM layout as the prior salvage test, added an existing processing journal, and recovered successfully. Original bytes were retained unchanged during recovery, but the final provenance list was empty. Changing the retained original afterward still returned `IntegrityResult.Valid`. Cloud original uploads also depend on those provenance entries, so the source original is no longer enumerated by that upload path.

The previous salvage tests created a bare incident without its normal earlier journal. They therefore covered the branch that retained the entry, which is why this escaped verification.

Sources: [replay source selection](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:333), [final transcript replacement](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/recorder/ForensicRecorderEngine.kt:473), [cloud original enumeration](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/EvidenceCloudBackup.kt:148).

Required repair: carry every authenticated recovery provenance entry into the staged replacement, including retries after a failed replay. Verify the original, derivative and transformation before final admission. Do not rewrite already-existing seals to retrofit missing provenance; preserve them and disclose their original coverage. Also qualify cloud retention of unsupported incomplete files: local ZIP export enumerates raw files, but progressive cloud backup enumerates registered chunks and provenance-linked originals.

### 2 Desktop recordings can be marked cloud saved without a recording upload

**P1. Additional inherited desktop wiring defect; separate from the repaired Finding 1 lock boundary. Reproduced with the actual production sync handler and controlled provider/storage dependencies.** The desktop branch marks a local record `synced`, sets `cloudSynced=true`, assigns an invented `enc_vault/2026/...webm` location and persists it before checking the cloud result. It ignores the boolean returned by `saveEvidenceToCloud`. That service serializes metadata and omits the binary Blob.

Both controlled cases—metadata save returning `false` and returning `true`—persisted the cloud-saved flags and reported success without a binary upload. This can stop normal retry selection because the record is no longer pending. Android's native segment/package backup is a different pipeline and its existing live-cloud results remain valid for their tested cases.

Sources: [desktop sync flags and ignored result](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/App.tsx:418>), [metadata-only cloud writer](</home/joe/Downloads/eviddex--secure-tamper-proof-evidence-logger-for-civilians (1)/src/services/firebaseDb.ts:102>).

Required repair: upload and verify the actual bytes, retain the returned storage key and receipt, and set backup completion only after successful media and metadata confirmation. Keep metadata anchoring and complete media backup distinct. The prior desktop acceptance followed Android evidence into the desktop; it did not qualify desktop-created recordings through this legacy writer.

### 3 A ZIP can claim passed integrity for a stale script

**P1. Additional native export wiring defect. The exporter defect is reproduced; the UI race is source-confirmed.** The detail screen verifies the current database's block, then exports `currentIncident`, chunks and bookmarks captured from its earlier Compose state. Those inputs are not loaded with the verified block as one transaction. The exporter accepts the caller's `verified=true` without checking that those exact supplied fields match the block.

The diagnostic verified an intact live database seal, then supplied an earlier transcript snapshot to the production exporter. Its ZIP claimed `localIntegrityCheck=passed` and `metadataProtected=true`, while its metadata hash disagreed with the included seal. The production manifest parser rejected it. The UI has a reachable completion/update race because Export remains available while capture data is changing. The dossier path has the same split between live verification and captured UI fields.

Sources: [detail export inputs](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:410), [dossier inputs](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:282), [exporter trust in verification flag](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/export/EvidencePackageExporter.kt:52).

Required repair: take an atomic incident/chunk/bookmark/block snapshot and verify the exact exported payload. Refuse mismatched seals or accurately label an unfinished snapshot. The previous export test passed freshly reloaded DAO values after Stop; it did not cover the changing UI snapshot.

### 4 Imported verification does not reread the stored manifest

**P1. Findings 5 and 10 remain incomplete. Reproduced.** The imported detail's Verify action passes its cached parsed snapshot to `ImportedEvidence.verify`. That method checks the cached metadata and current media files but never rereads the retained manifest or its expected SHA-256. The UI then records a successful observation under the original manifest hash.

After the diagnostic changed the stored manifest, verifying the already-loaded snapshot still returned Valid. The import-time digest check and export-time manifest check do not close this manual recheck path.

Sources: [imported Verify action](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/ImportedEvidenceDetail.kt:41), [snapshot-only verifier](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/ImportedEvidence.kt:66).

Required repair: authenticate and hash the current stored manifest, parse that exact byte snapshot and verify its media/provenance. Bind the receipt to the bytes actually read. Include source identity validation and fail visibly if the manifest is missing or corrupt.

### 5 A damaged import disappears and repeated import skips its repair

**P2. Findings 5 and 10 remain incomplete. Reproduced.** Refresh suppresses malformed or digest-mismatched imports through `runCatching(...).getOrNull()` and `mapNotNull`. The original files remain on disk, but the Vault drops the record without an alert. The cache predicate checks only whether its directory exists, so importing the same healthy cloud manifest again skips the damaged local copy.

The diagnostic first displayed a valid imported record, then changed its stored manifest. Refresh hid it; its directory remained; the production existence predicate still returned true. This is an availability and repair problem, not evidence that the original capture ledger was overwritten.

Sources: [silent omission](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/ImportedEvidence.kt:27), [directory-only cache predicate](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/ImportedEvidence.kt:26), [restore skip](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/cloud/CloudVaultRestore.kt:51).

Required repair: keep a visible failed import entry and allow a verified replacement download. Quarantine the damaged copy so its original bytes remain inspectable. Do not erase or merge it into the capture ledger.

### 6 Integrity feedback still has missing seal and corrupt receipt gaps

**P2. Finding 10 remains incomplete. Components reproduced; UI consequences are source-confirmed.** The detail screen's missing-block failure returns Tampered without publishing a receipt. A receipt cannot apply to a null block. Full-ledger verification also publishes receipts only by iterating existing blocks, so an orphan sealed incident has no block through which to publish its failure. The Needs review filter therefore has no equivalent observation for that case.

Separately, `VerificationReceipts.load()` has no recovery around decoding/decryption/JSON parsing. A malformed auxiliary observation store throws during construction. The Vault accesses this lazy store without a catch, so auxiliary receipt corruption can prevent the evidence interface from opening even when its media and database are intact. The diagnostic demonstrated the constructor exception; it did not damage an installed phone's preferences.

Sources: [missing-block result without receipt](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/EvidenceDetailScreen.kt:349), [receipt binding and load](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/crypto/VerificationReceipts.kt:11), [per-block publication](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/ledger/LedgerScreen.kt:137), [review filter](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/vault/VaultScreen.kt:106).

Required repair: retain incident-level missing-seal observations without changing captured fields; surface unreadable auxiliary state as a warning and preserve/quarantine its bytes. A further source-confirmed wording gap is that successful legacy V1 receipts claim metadata and transcript were checked even though that seal authenticates neither; make the receipt's coverage match `legacyBlocks`.

### 7 Assistant cancellation can leave the other operation busy

**P2. Finding 11 has incomplete cancellation wiring. Source-confirmed; no rapid-action device reproducer was run.** Reports and questions now share one `analysisJob`, but they keep separate busy flags. Starting a report cancels an outstanding question without clearing `isQuestionLoading`; starting a question cancels a report without clearing `isAnalyzing`. Neither coroutine has cancellation cleanup in `finally`. A cancelled question can leave subsequent Send actions blocked until the selected snapshot changes or the screen is recreated.

The selected-ID transaction flow and response fingerprint checks correctly fix the original mixed/stale context path. The remaining problem was introduced by cancelling a shared job without managing both types of operation state. The previous assistant device test exercised updates and A-to-B selection, not cross-cancellation between report and question actions.

Sources: [report cancellation and completion](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:227), [question cancellation and completion](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:412), [available report actions](/home/joe/Downloads/EVIDDEX-App/app/src/main/java/com/example/ui/analyst/AiAnalystScreen.kt:454).

Required repair: separate the jobs or use operation ownership with guarded cancellation cleanup. An old cancelled job must not clear the busy state belonging to a newer job.

## Verdicts on all twelve original findings

1. **Desktop lock and PIN boundary: fixed in the reviewed paths.** Exact PIN matching, no startup replacement, vault/account leases and late-result guards are present. Three fresh PIN/session/signed WebAuthn proof checks passed. The earlier authenticated browser results still match current source; physical authenticator UI remains unqualified.
2. **No microphone samples: original indefinite-ready defect fixed.** Readiness follows samples and audio/video watchdogs bound no-input/silencing stalls. Recorded-silence behavior has emulator evidence. Physical routing, privacy-switch behavior and transient route recovery still need phone acceptance.
3. **Interrupted WAV: incomplete.** Derivative creation and byte retention work, but a prior journal can remove the provenance from its final seal. Unsupported incomplete files also need a qualified cloud-retention path.
4. **Storage work blocking capture: core handoff fixed, sustained acceptance open.** Protection/hash/Room registration are separated from the capture callback with a bounded three-file handoff. Video muxing/fsync/validation still execute in the encoded output consumer; prolonged slow-storage/OEM behavior and detection of shorter acquisition gaps were not qualified by the database-gate test.
5. **Independent cloud histories: normal imports fixed, corruption handling incomplete.** Separate namespaces preserve block-1 histories, pending copies and nonempty local vaults. Stored-manifest verification, visible corruption handling and repair downloads remain defective.
6. **Startup receipts and preparation cancellation: fixed in the reviewed paths.** Recorder, Home and Call bind requests and retain permission snapshots. Foreground refusal and preparation cancellation are covered. No new late-start defect was found.
7. **Bookmark time: fixed.** Position/time are captured before the writer queue and saved counts advance after commit. The delayed-writer regression passed again.
8. **Notice terminal event: fixed for the original Stop race.** Lazy notice admission, the owned Stop barrier and terminal append guard close the reproduced omission. This establishes event logging, not remote notice audibility or consent.
9. **Script export lifecycle: fixed for the tested flow.** Activity-owned result registration, protected journal/snapshot and shared controller lock are present. Earlier real Documents-picker/recreation/relock acceptance matches current code. True process death and additional document providers still need acceptance. The separate full ZIP/dossier snapshot defect above does not invalidate the script-picker test.
10. **Integrity review feedback: incomplete.** Ordinary failed checks persist without rewriting seals, but imported manifests, missing blocks, corrupt auxiliary state and legacy receipt wording need repair.
11. **Assistant context: data selection fixed, cancellation state incomplete.** Atomic ID-bound flows and fingerprints prevent mixed context; shared-job busy flags remain faulty.
12. **Privacy and encryption text: corrected.** Settings and privacy disclose SQLCipher, protected completed media, active-segment timing, provider-readable cloud copies and readable exports. They no longer claim encryption is unimplemented.

## Fresh verification and preservation

The fresh native run passed the **153 existing regression tests** and **six additional diagnostic tests**, with zero failures/errors/skips across 21 suites. The diagnostics intentionally assert the defects above; their passing result is not evidence of remediation. Desktop type checking and the temporary production/PWA build passed, as did three PIN/session/WebAuthn proof tests and five bridge tests. The controlled desktop sync reproducer established both false-backup cases without contacting Firebase.

All **263 frozen source/configuration/key/asset files** still match the repair inventory. The canonical app APK remains `eb5e79d15a62973df2eb3ed5d6d35c264535872e81dc1fe7e95765178dcfd57c`; the test APK remains `24472a6a6299d2a5d3d3645ec758210c6ab300374bcf58557a53c53c4219334f`. `EvidenceSeal.kt`, `DeviceCipher.kt` and `EvidenceDatabase.kt` still match their pre-repair hashes. The original signing key and 26 asset/model files are unchanged.

The first additional preservation attempt could not run because shutdown had discarded the earlier disposable read-only emulator overlay. The fresh run used an empty disposable emulator: install preserved original APK, seed only synthetic V1/V2/unsealed records, update in place to the delivered APK, then run `PreservationTest`. Both raw instrumentation results returned start code 1 and pass code 0, without skips. Original media SHA-256/lengths, transcripts, canonical metadata, block numbers and seal hashes survived unchanged. No uninstall, app-data clear or resealing of those originals was used.

This review does not establish the contents of an uninspected physical phone. The remaining recovery-original authentication flaw concerns coverage of newly recovered evidence; it does not justify rewriting existing seals. Repair future behavior and preserve any old limited-coverage seals with an accurate explanation.

The highest priorities are recovery provenance, truthful desktop backup completion and verification of the exact exported/imported bytes. Keep the original seal payloads immutable throughout the next repair.
