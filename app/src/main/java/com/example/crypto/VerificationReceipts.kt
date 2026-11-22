package com.example.crypto

import android.content.Context
import android.util.Base64
import com.example.data.model.LedgerBlock
import com.example.security.DeviceCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class VerificationReceipt(val incidentId: String, val blockHash: String, val valid: Boolean, val reason: String, val checkedAt: Long) {
    fun applies(block: LedgerBlock?) = block != null && block.incidentId == incidentId && block.blockHash == blockHash
    fun applies(incident: com.example.data.model.Incident?, block: LedgerBlock?) = applies(block) ||
        (block==null && incident!=null && incident.isSealed && incident.id==incidentId && blockHash==VerificationReceipts.missingSealIdentity(incident))
}
/** Verification observations never alter a recording, transcript or its immutable seal. */
class VerificationReceipts(context: Context,
    private val encrypt: (ByteArray) -> ByteArray = { DeviceCipher.encrypt(it, "verification-receipts-v1".toByteArray()) },
    private val decrypt: (ByteArray) -> ByteArray = { DeviceCipher.decrypt(it, "verification-receipts-v1".toByteArray()) }
) {
    private val prefs = context.getSharedPreferences("eviddex_verification_receipts", Context.MODE_PRIVATE)
    private val warningState=MutableStateFlow<String?>(runCatching { prefs.getString("warning",null) }.getOrNull())
    val warning=warningState.asStateFlow()
    private val state = MutableStateFlow(load())
    val receipts = state.asStateFlow()
    private fun load(): Map<String, VerificationReceipt> {
        val stored=prefs.all["protected"] ?: return emptyMap()
        val encoded=stored.toString()
        return try {
            check(stored is String) { "Unsupported auxiliary receipt value." }
            val rows = JSONObject(String(decrypt(Base64.decode(encoded, Base64.NO_WRAP)), Charsets.UTF_8))
            rows.keys().asSequence().associateWith { id -> rows.getJSONObject(id).let {
                VerificationReceipt(id,it.getString("blockHash"),it.getBoolean("valid"),it.getString("reason"),it.getLong("checkedAt"))
            } }
        } catch(e: Exception) {
            val message="Verification history is unreadable. Previous observations were retained; recheck evidence before relying on a passed status."
            // Auxiliary history must never prevent opening the vault or modify captured evidence.
            // Preserve the exact encoded bytes before allowing a fresh observation store.
            prefs.edit().putString("quarantine:${System.currentTimeMillis()}:${java.util.UUID.randomUUID()}",encoded)
                .remove("protected").putString("warning",message).commit()
            warningState.value=message
            emptyMap()
        }
    }
    companion object {
        fun missingSealIdentity(incident: com.example.data.model.Incident) = "missing-seal:"+EvidenceSeal.metadataHash(incident,emptyList(),emptyList())
    }
    fun recordMissingSeal(incident: com.example.data.model.Incident, result: IntegrityResult.Tampered) {
        require(incident.isSealed && incident.id==result.incidentId)
        recordArtifact(incident.id,missingSealIdentity(incident),result)
    }
    fun record(block: LedgerBlock, result: IntegrityResult) = recordArtifact(block.incidentId,block.blockHash,result)
    /** Imported observations bind the original immutable manifest instead of joining device ledger rows. */
    @Synchronized fun recordArtifact(id: String, expectedHash: String, result: IntegrityResult) {
        val receipt = VerificationReceipt(id,expectedHash,result is IntegrityResult.Valid,
            (result as? IntegrityResult.Tampered)?.reason ?: when {
                (result as IntegrityResult.Valid).totalBlocksVerified==0 -> "Available media checked; no final seal authenticates transcript or metadata."
                result.legacyBlocks>0 -> "Legacy V1 media and bookmarks checked; transcript and captured metadata are not authenticated by this seal."
                else -> "Media, metadata, transcript and bookmarks checked against this seal."
            } + (result as? IntegrityResult.Valid)?.coverageWarnings.orEmpty().joinToString(prefix=if((result as? IntegrityResult.Valid)?.coverageWarnings.orEmpty().isEmpty()) "" else " ",separator=" "), System.currentTimeMillis())
        val next = state.value + (id to receipt)
        val json = JSONObject().apply { next.forEach { (id,row) -> put(id,JSONObject().put("blockHash",row.blockHash).put("valid",row.valid).put("reason",row.reason).put("checkedAt",row.checkedAt)) } }
        check(prefs.edit().putString("protected",Base64.encodeToString(encrypt(json.toString().toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)).commit()) { "Verification receipt could not be saved; original evidence retained." }
        state.value = next
    }
}
