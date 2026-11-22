package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.security.*
import com.example.crypto.Sha256Util
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class EncryptedStorageTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Before fun onlyDedicatedDevice() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("productionVerification")=="true")
        prepareTestVault(context)
    }
    @Test fun mediaEncryptionPreservesOriginalHashesAndRejectsChangedCiphertext() {
        val file=File(context.cacheDir,"encryption-probe.wav")
        val original=ByteArray(10001) { (it%251).toByte() };file.writeBytes(original)
        try {
            val hash=Sha256Util.hashFile(file)
            EvidenceFiles.protect(file)
            assertTrue(EvidenceFiles.encrypted(file));assertEquals(original.size.toLong(),EvidenceFiles.length(file))
            assertArrayEquals(original,EvidenceFiles.bytes(file));assertEquals(hash,Sha256Util.hashFile(file))
            EvidenceFiles.protect(file);assertEquals(hash,Sha256Util.hashFile(file))
            EvidenceFiles.dataSource(file).use { source -> val buffer=ByteArray(50);assertEquals(50,source.readAt(9900,buffer,0,50));assertArrayEquals(original.copyOfRange(9900,9950),buffer) }
            val damaged=file.readBytes();damaged[damaged.lastIndex]=(damaged.last().toInt() xor 1).toByte();file.writeBytes(damaged)
            assertTrue(runCatching { EvidenceFiles.bytes(file) }.isFailure)
        } finally { file.delete() }
    }
    @Test fun plaintextDatabaseMigrationPreservesAllValuesAndIsRepeatable() {
        val name="migration-probe.db";val file=context.getDatabasePath(name)
        context.deleteDatabase(name)
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use { db ->
                db.execSQL("CREATE TABLE records (id INTEGER PRIMARY KEY, text TEXT, binary BLOB, empty TEXT)")
                db.execSQL("INSERT INTO records VALUES (1, ?, ?, NULL)",arrayOf("English y español: grabación",byteArrayOf(0,1,2,-1)))
                db.version=2
            }
            val key=EncryptedDatabase.prepare(context,name)
            assertFalse(String(file.readBytes().take(16).toByteArray()).startsWith("SQLite format"))
            net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(file.path,String(key),null,0,null).use { db ->
                assertEquals(2,db.version)
                db.rawQuery("SELECT * FROM records",null).use { cursor -> assertTrue(cursor.moveToFirst());assertEquals("English y español: grabación",cursor.getString(1));assertArrayEquals(byteArrayOf(0,1,2,-1),cursor.getBlob(2));assertTrue(cursor.isNull(3));assertFalse(cursor.moveToNext()) }
            }
            assertArrayEquals(key,EncryptedDatabase.prepare(context,name))
        } finally { context.deleteDatabase(name);File(context.noBackupFilesDir,"$name.key.gcm").delete();File(context.noBackupFilesDir,"$name.before-encryption.gcm").delete() }
    }
}
