package com.example.crypto

import com.example.data.local.EvidenceDao
import com.example.data.model.LedgerBlock
import kotlinx.coroutines.CancellationException
import java.io.File

sealed class IntegrityResult {
    data class Valid(
        val totalBlocksVerified: Int,
        val totalChunksVerified: Int,
        val verifiedAt: Long = System.currentTimeMillis(),
        val legacyBlocks: Int = 0,
        val coverageWarnings: List<String> = emptyList()
    ) : IntegrityResult()
    data class Tampered(val blockNumber: Long, val incidentId: String, val reason: String) : IntegrityResult()
}

class LedgerVerifier(private val dao: EvidenceDao) {
    suspend fun verifyAllLedgers(blocks: List<LedgerBlock>): IntegrityResult {
        return verify(blocks, 1, Sha256Util.GENESIS_HASH, checkCoverage = true)
    }

    /** Checks one captured incident against its seal, without claiming a full ledger audit. */
    suspend fun verifyIncident(block: LedgerBlock): IntegrityResult =
        verify(listOf(block), block.blockNumber, block.prevBlockHash, checkCoverage = false)

    private suspend fun verify(blocks: List<LedgerBlock>, firstNumber: Long, previousHash: String, checkCoverage: Boolean): IntegrityResult {
        var expectedPrevHash = previousHash
        var expectedNumber = firstNumber
        var verifiedChunks = 0
        var legacyBlocks = 0
        val warnings=mutableListOf<String>()
        val seenIncidents = mutableSetOf<String>()
        for (block in blocks.sortedBy { it.blockNumber }) {
            fun invalid(reason: String) = IntegrityResult.Tampered(block.blockNumber, block.incidentId, reason)
            try {
                if (block.blockNumber != expectedNumber++) return invalid("Missing, duplicate, or reordered ledger block.")
                if (!seenIncidents.add(block.incidentId)) return invalid("Duplicate incident seal.")
                if (block.sealVersion !in 1..2) return invalid("Unsupported seal version.")
                if (block.prevBlockHash != expectedPrevHash) return invalid("Previous ledger hash mismatch.")
                if (EvidenceSeal.blockHash(block) != block.blockHash) return invalid("Ledger block hash mismatch.")
                val incident = dao.getIncidentById(block.incidentId) ?: return invalid("Sealed incident is missing.")
                if (!incident.isSealed) return invalid("Incident is not sealed.")
                if (incident.caseNumber != block.caseNumber) return invalid("Case identifier mismatch.")
                if (incident.genesisHash != Sha256Util.GENESIS_HASH &&
                    !(block.sealVersion == 1 && incident.genesisHash == block.prevBlockHash)) {
                    return invalid("Incident genesis hash mismatch.")
                }
                val chunks = dao.getChunksForIncident(block.incidentId)
                if (chunks.isEmpty()) return invalid("Seal contains no media chunks.")
                if (chunks.size != block.chunkCount || chunks.size != incident.totalChunks) return invalid("Media chunk count mismatch.")
                var rollingHash = incident.genesisHash
                var totalBytes = 0L
                val hashes = mutableListOf<String>()
                chunks.forEachIndexed { index, chunk ->
                    if (chunk.incidentId != incident.id || chunk.chunkIndex != index) return invalid("Media sequence gap at chunk $index.")
                    val file = File(chunk.filePath)
                    if (!file.isFile || !file.canRead()) return invalid("Missing or unreadable media chunk $index.")
                    if (com.example.security.EvidenceFiles.length(file) <= 44L || com.example.security.EvidenceFiles.length(file) != chunk.byteLength) return invalid("Media size mismatch at chunk $index.")
                    val contentHash = Sha256Util.hashFile(file)
                    if (contentHash != chunk.chunkContentHash) return invalid("Media hash mismatch at chunk $index.")
                    val chainedHash = Sha256Util.computeChainedHash(rollingHash, index, chunk.byteLength, contentHash)
                    if (chunk.prevChainHash != rollingHash || chunk.chainedHash != chainedHash) return invalid("Rolling hash mismatch at chunk $index.")
                    rollingHash = chainedHash
                    totalBytes = Math.addExact(totalBytes, com.example.security.EvidenceFiles.length(file))
                    hashes.add(contentHash)
                }
                if (totalBytes != incident.totalSizeBytes || totalBytes != block.byteSize) return invalid("Total media size mismatch.")
                if (rollingHash != incident.finalChainHash) return invalid("Final rolling hash mismatch.")
                com.example.recorder.RecoveryArtifacts.validate(incident,chunks)
                warnings.addAll(com.example.recorder.RecoveryArtifacts.coverageWarnings(incident,chunks))
                val bookmarks = dao.getBookmarksForIncident(incident.id)
                for (bookmark in bookmarks) {
                    if (bookmark.incidentId != incident.id || EvidenceSeal.bookmarkHash(bookmark, block.sealVersion) != bookmark.bookmarkHash) {
                        return invalid("Bookmark content hash mismatch.")
                    }
                    hashes.add(bookmark.bookmarkHash)
                }
                val root = MerkleTreeUtil.calculateMerkleRoot(hashes)
                if (root != incident.merkleRoot || root != block.merkleRoot) return invalid("Merkle root mismatch.")
                if (block.sealVersion == 2 && EvidenceSeal.metadataHash(incident, chunks, bookmarks) != block.metadataHash) {
                    return invalid("Captured metadata or transcript hash mismatch.")
                }
                if (block.sealVersion == 1) legacyBlocks++
                verifiedChunks += chunks.size
                expectedPrevHash = block.blockHash
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return invalid("Evidence could not be verified: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (checkCoverage) {
            val orphan = dao.getSealedIncidentsSnapshot().firstOrNull { it.id !in seenIncidents }
            if (orphan != null) return IntegrityResult.Tampered(0, orphan.id, "Sealed incident has no ledger block.")
        }
        return IntegrityResult.Valid(blocks.size, verifiedChunks, legacyBlocks = legacyBlocks,coverageWarnings=warnings.distinct())
    }
}
