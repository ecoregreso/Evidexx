package com.example.pdf

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.example.data.model.*
import com.example.stealth.StealthPreferences
import java.io.File

class LegalPdfGenerator(private val context: Context) {
    fun generateLegalDossier(incident: Incident, bookmarks: List<IncidentBookmark>, chunks: List<EvidenceChunk>, integrityVerified: Boolean = false): File {
        val prefs = StealthPreferences(context)
        val sections = EvidenceReport.sections(incident, bookmarks, chunks, integrityVerified, prefs.custodianName, prefs.jurisdiction)
        val output = File.createTempFile("EVIDDEX_REPORT_", ".pdf", File(context.cacheDir, "legal_reports").apply { mkdirs() })
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 11f; typeface = Typeface.DEFAULT }
        var number = 0
        var page: PdfDocument.Page? = null
        var y = 50f
        fun nextPage() {
            page?.let { document.finishPage(it) }
            page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, ++number).create())
            y = 50f
            page!!.canvas.drawText("EVIDDEX • Page $number", 40f, 818f, paint)
        }
        try {
            nextPage()
            sections.forEach { section ->
                section.split('\n').forEach { paragraph ->
                    var remaining = paragraph
                    if (remaining.isEmpty()) y += 15f
                    while (remaining.isNotEmpty()) {
                        if (y > 785f) nextPage()
                        var count = paint.breakText(remaining, true, 515f, null).coerceAtLeast(1)
                        if (count < remaining.length && count > 0 && Character.isHighSurrogate(remaining[count - 1])) count--
                        count = count.coerceAtLeast(if (remaining.length > 1 && Character.isHighSurrogate(remaining[0])) 2 else 1)
                        page!!.canvas.drawText(remaining.substring(0, count), 40f, y, paint)
                        remaining = remaining.substring(count); y += 15f
                    }
                }
                y += 12f
            }
            page?.let { document.finishPage(it) }; page = null
            output.outputStream().use { document.writeTo(it) }
            return output
        } catch (e: Exception) { output.delete(); throw e }
        finally { page?.let { document.finishPage(it) }; document.close() }
    }
    fun sharePdf(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share evidence report"))
    }
}
