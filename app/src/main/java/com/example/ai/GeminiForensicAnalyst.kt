package com.example.ai

import android.content.Context
import com.example.cloud.EvidenceCloudBackup
import com.example.cloud.awaitCloud
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.stealth.StealthPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class ForensicAnalysisType(val title: String) {
    EXECUTIVE_SUMMARY("Executive Summary & Probable Cause Overview"),
    CHRONOLOGICAL_TIMELINE("Chronological Timeline of Events"),
    INCONSISTENCY_CHECK("Witness & Statement Inconsistency Analysis"),
    DEPOSITION_QUESTIONS("Suggested Deposition & Police Report Questions")
}

data class ForensicAnalysisReport(
    val type: ForensicAnalysisType,
    val content: String,
    val generatedAt: Long = System.currentTimeMillis()
)

open class GeminiForensicAnalyst(private val context: Context? = null) {

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(70, TimeUnit.SECONDS)
        .build()

    private fun resolveServerUrl(): String =
        context?.let { StealthPreferences(it).serverUrl } ?: StealthPreferences.DEFAULT_SERVER_URL

    suspend fun checkHealth(targetUrl: String = resolveServerUrl()): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = targetUrl.trim().trimEnd('/').ifEmpty { StealthPreferences.DEFAULT_SERVER_URL }
            val request = Request.Builder()
                .url("$cleanUrl/api/health")
                .header("User-Agent", "EVIDDEX-Android")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                    return@withContext Result.failure(Exception(errMsg.ifBlank { "HTTP ${response.code}" }))
                }
                val json = JSONObject(body)
                if (json.optString("status") != "ok") {
                    return@withContext Result.failure(Exception("Unexpected health response"))
                }
                val aiEnabled = json.optBoolean("aiEnabled", false)
                val chatModel = json.optString("chatModel", "Cloud AI")
                val msg = if (aiEnabled) {
                    "Connected ($chatModel active)"
                } else {
                    "Connected to server (Cloud AI key not active on server)"
                }
                Result.success(msg)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    open suspend fun analyzeIncident(incident: Incident, bookmarks: List<IncidentBookmark>, chunks: List<EvidenceChunk>, type: ForensicAnalysisType): Result<ForensicAnalysisReport> = withContext(Dispatchers.IO) {
        try {
            val context = buildCaseContext(incident, bookmarks, chunks)
            val prompt = "Perform forensic analysis of type '${type.title}' on the following evidence:\n\n$context"

            val response = callChatApi(prompt, "complex")
            Result.success(ForensicAnalysisReport(type, response))
        } catch (e: Exception) {
            Result.success(
                ForensicAnalysisReport(
                    type,
                    "Cloud AI unavailable (${e.message ?: "network error"}). Displaying local record facts:\n\n" +
                        generateLocalForensicReport(incident, bookmarks, chunks, type)
                )
            )
        }
    }

    open suspend fun askCustomQuestion(incident: Incident, bookmarks: List<IncidentBookmark>, chunks: List<EvidenceChunk>, question: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val context = buildCaseContext(incident, bookmarks, chunks)
            val prompt = "Based on this evidence:\n\n$context\n\nQuestion: $question"

            val response = callChatApi(prompt, "general")
            Result.success(response)
        } catch (e: Exception) {
            Result.success(
                "Cloud AI unavailable (${e.message ?: "network error"}). Displaying local record facts:\n\n" +
                    buildCaseContext(incident, bookmarks, chunks)
            )
        }
    }

    private suspend fun callChatApi(prompt: String, taskType: String): String {
        val json = JSONObject().apply {
            put("customPrompt", prompt)
            put("taskType", taskType)
            put("messages", JSONArray())
        }

        val target = "${resolveServerUrl()}/api/chat".toHttpUrl()
        val request = Request.Builder()
            .url(target)
            .header("User-Agent", "EVIDDEX-Android")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .apply {
                val user = context?.let { EvidenceCloudBackup.auth(it).currentUser }
                if (target.isHttps && user != null && !user.isAnonymous) {
                    user.getIdToken(false).awaitCloud().token?.let { header("Authorization", "Bearer $it") }
                }
            }
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errMsg = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                throw Exception(errMsg.ifBlank { "Server error: ${response.code}" })
            }
            if (body.isBlank()) throw Exception("Empty response body")
            val result = JSONObject(body)
            return result.optString("response", "No AI response available.")
        }
    }

    private fun buildCaseContext(
        incident: Incident,
        bookmarks: List<IncidentBookmark>,
        chunks: List<EvidenceChunk>
    ): String {
        return buildString {
            appendLine("=== CASE RECORD ===")
            appendLine("Case Number: ${incident.caseNumber}")
            appendLine("Title: ${incident.title}")
            appendLine("Timestamp: ${java.util.Date(incident.timestamp)}")
            appendLine("Duration: ${incident.durationMs / 1000} seconds")
            appendLine("GPS: Latitude ${incident.latitude}, Longitude ${incident.longitude}, Altitude ${incident.altitude}m")
            appendLine("Location Description: ${incident.locationDescription}")
            appendLine("Genesis Hash: ${incident.genesisHash}")
            appendLine("Final Rolling Chain Hash: ${incident.finalChainHash}")
            appendLine("Merkle Tree Root: ${incident.merkleRoot}")
            appendLine("Sealed Status: ${if (incident.isSealed) "SEALED" else "UNSEALED"}")
            appendLine("Stored media: ${chunks.size} segments, ${incident.mediaType}")
            appendLine()
            appendLine("=== BOOKMARKED MOMENTS (${bookmarks.size}) ===")
            bookmarks.forEachIndexed { i, b ->
                appendLine("[+${b.elapsedDurationMs / 1000}s] TAG: ${b.tag} | Notes: ${b.notes} | GPS: (${b.latitude}, ${b.longitude})")
            }
            appendLine()
            appendLine("=== SPEECH SCRIPT ===")
            appendLine(incident.transcript.ifBlank { "No recognized speech entries are present." })
        }
    }

    private fun generateLocalForensicReport(
        incident: Incident,
        bookmarks: List<IncidentBookmark>,
        chunks: List<EvidenceChunk>,
        type: ForensicAnalysisType
    ): String = "LOCAL RECORD SUMMARY\n" +
        "Requested view: ${type.title}\n" +
        "This output lists stored facts. No AI interpretation was performed.\n\n" +
        buildCaseContext(incident, bookmarks, chunks)
}
