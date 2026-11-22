package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.data.model.IncidentBookmark
import com.example.data.model.LedgerBlock

@Database(
    entities = [
        Incident::class,
        EvidenceChunk::class,
        IncidentBookmark::class,
        LedgerBlock::class,
        com.example.data.model.TranscriptionAttempt::class
    ],
    version = 3,
    exportSchema = false
)
abstract class EvidenceDatabase : RoomDatabase() {
    abstract fun evidenceDao(): EvidenceDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS transcription_attempts (id TEXT NOT NULL PRIMARY KEY, incidentId TEXT NOT NULL, createdAt INTEGER NOT NULL, sourceTranscript TEXT NOT NULL, previousTranscript TEXT NOT NULL, speech TEXT NOT NULL, state TEXT NOT NULL, processedChunks INTEGER NOT NULL, error TEXT NOT NULL, FOREIGN KEY(incidentId) REFERENCES incidents(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transcription_attempts_incidentId ON transcription_attempts (incidentId)")
            }
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE ledger_blocks ADD COLUMN sealVersion INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE ledger_blocks ADD COLUMN metadataHash TEXT NOT NULL DEFAULT ''")
            }
        }
        @Volatile
        private var INSTANCE: EvidenceDatabase? = null

        fun getInstance(context: Context): EvidenceDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE?.let { return@synchronized it }
                val passphrase = com.example.security.EncryptedDatabase.prepare(context, "eviddex_vault.db")
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    EvidenceDatabase::class.java,
                    "eviddex_vault.db"
                )
                    .openHelperFactory(net.zetetic.database.sqlcipher.SupportOpenHelperFactory(passphrase))
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
