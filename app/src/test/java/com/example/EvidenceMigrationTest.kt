package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.Sha256Util
import com.example.data.local.EvidenceDatabase
import com.example.data.model.Incident
import com.example.data.model.LedgerBlock
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EvidenceMigrationTest {
    @Test fun upgradePreservesExistingIncidentAndLedger() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-${UUID.randomUUID()}.db"
        val original = Room.databaseBuilder(context, EvidenceDatabase::class.java, name).build()
        val id = "old-incident"
        original.evidenceDao().insertIncident(Incident(id, "OLD-CASE", "Existing evidence", 1,
            "AUDIO", 5, 1, 128, Sha256Util.GENESIS_HASH, "chain", "root", true))
        original.evidenceDao().insertBlock(LedgerBlock(1, id, "OLD-CASE", 6,
            Sha256Util.GENESIS_HASH, "block", "root", 1, 128))
        original.close()
        val path = context.getDatabasePath(name)
        // Reproduce the exact V1 columns and user version before opening the upgraded database.
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("ALTER TABLE ledger_blocks DROP COLUMN sealVersion")
            it.execSQL("ALTER TABLE ledger_blocks DROP COLUMN metadataHash")
            it.execSQL("DROP TABLE transcription_attempts")
            it.version = 1
        }
        val upgraded = Room.databaseBuilder(context, EvidenceDatabase::class.java, name)
            .addMigrations(EvidenceDatabase.MIGRATION_1_2, EvidenceDatabase.MIGRATION_2_3).build()
        try {
            assertEquals("Existing evidence", upgraded.evidenceDao().getIncidentById(id)!!.title)
            val old = upgraded.evidenceDao().getBlockForIncident(id)!!
            assertEquals("block", old.blockHash)
            assertEquals(1, old.sealVersion)
            assertEquals("", old.metadataHash)
        } finally { upgraded.close(); context.deleteDatabase(name) }
    }
    @Test fun versionTwoUpgradeOnlyAddsJournalAndPreservesSealedMetadata() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "v2-${UUID.randomUUID()}.db"
        val original = Room.databaseBuilder(context, EvidenceDatabase::class.java, name).build()
        val incident = Incident("v2", "CASE", "Existing sealed evidence", 123, "VIDEO", 500, 0, 0,
            Sha256Util.GENESIS_HASH, "chain", "root", true, transcript = "[+00:01] Speaker 1: Hola")
        val block = LedgerBlock(1, "v2", "CASE", 456, Sha256Util.GENESIS_HASH, "block", "root", 0, 0,
            sealVersion = 2, metadataHash = "existing-metadata-hash")
        original.evidenceDao().insertIncident(incident); original.evidenceDao().insertBlock(block); original.close()
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE transcription_attempts"); it.version = 2
        }
        val upgraded = Room.databaseBuilder(context, EvidenceDatabase::class.java, name)
            .addMigrations(EvidenceDatabase.MIGRATION_2_3).build()
        try {
            assertEquals(incident, upgraded.evidenceDao().getIncidentById("v2"))
            assertEquals(block, upgraded.evidenceDao().getBlockForIncident("v2"))
            assertNull(upgraded.evidenceDao().getLatestTranscriptionAttempt("v2"))
        } finally { upgraded.close(); context.deleteDatabase(name) }
    }
}
