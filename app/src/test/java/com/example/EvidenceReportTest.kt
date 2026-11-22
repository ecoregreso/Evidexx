package com.example
import com.example.data.model.*
import com.example.pdf.EvidenceReport
import org.junit.Test
import org.junit.Assert.*

class EvidenceReportTest {
    @Test fun unverifiedReportKeepsAllTextAndBookmarksWithoutInventingConclusions() {
        val script=(1..150).joinToString("\n") { "$it: Español: ¿Qué ocurrió? English words." }
        val incident=Incident("id","case","Long report",1,"AUDIO",12000,0,0,"g","f","",false,transcript=script)
        val bookmarks=(1..20).map { IncidentBookmark("b$it","id",it.toLong(),it*1000L,"Tag $it","Full note $it "+"x".repeat(200)) }
        val text=EvidenceReport.sections(incident,bookmarks,emptyList(),false,"Chosen custodian","Chosen jurisdiction").joinToString("\n")
        assertTrue(text.contains(script));bookmarks.forEach { assertTrue(text.contains(it.notes)) }
        assertTrue(text.contains("NOT VERIFIED"));assertTrue(text.contains("Unavailable or not established"))
        assertTrue(text.contains("Chosen custodian"));assertTrue(text.contains("Chosen jurisdiction"))
        assertFalse(text.contains("confirm localized"));assertFalse(text.contains("Probable Cause:"))
        assertFalse(text.contains("COURT ADMISSIBLE"));assertTrue(text.contains("No analysis stored"))
    }
}
