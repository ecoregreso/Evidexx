package com.example.security

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/** Verified, restart-safe conversion. Never uses destructive Room migration or changes record fields. */
object EncryptedDatabase {
    @Synchronized fun prepare(context:Context, name:String):ByteArray {
        System.loadLibrary("sqlcipher")
        val file=context.getDatabasePath(name);file.parentFile!!.mkdirs()
        val keyFile=File(context.noBackupFilesDir,"$name.key.gcm")
        val key=if(keyFile.exists()) DeviceCipher.decrypt(keyFile.readBytes(),name.toByteArray()) else {
            check(!file.exists() || plaintext(file)) { "Device encryption key is unavailable. Restore from an exported evidence package." }
            val generated=ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.toByteArray()
            val partial=File(keyFile.path+".partial")
            partial.outputStream().use { it.write(DeviceCipher.encrypt(generated,name.toByteArray()));it.fd.sync() }
            check(partial.renameTo(keyFile));generated
        }
        val previous=File(file.path+".migration-original")
        if(!file.exists() && previous.exists()) check(previous.renameTo(file))
        if(file.exists() && plaintext(file)) migrate(context,file,previous,key)
        if(previous.exists()) {
            // A crash after promotion leaves the original intact until the promoted DB is readable.
            open(file,key).use { check(it.isDatabaseIntegrityOk) }
            saveEncryptedBackup(context,previous,name);check(previous.delete())
        }
        return key
    }
    private fun plaintext(file:File):Boolean = file.inputStream().use { input -> val head=ByteArray(16);input.read(head);String(head,Charsets.US_ASCII).startsWith("SQLite format 3") }
    private fun open(file:File,key:ByteArray) = SQLiteDatabase.openDatabase(file.path,String(key,Charsets.UTF_8),null,SQLiteDatabase.OPEN_READWRITE,null)
    private fun fingerprint(db:SQLiteDatabase):String {
        val digest=MessageDigest.getInstance("SHA-256")
        val tables=mutableListOf<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",null).use { while(it.moveToNext()) tables.add(it.getString(0)) }
        for(table in tables) {
            require(table.matches(Regex("[A-Za-z_][A-Za-z_0-9]*")))
            digest.update(table.toByteArray())
            db.rawQuery("SELECT * FROM \"$table\" ORDER BY rowid",null).use { cursor ->
                while(cursor.moveToNext()) for(i in 0 until cursor.columnCount) {
                    val value=if(cursor.isNull(i)) byteArrayOf() else if(cursor.getType(i)==android.database.Cursor.FIELD_TYPE_BLOB) cursor.getBlob(i) else cursor.getString(i).toByteArray(Charsets.UTF_8)
                    digest.update("${cursor.getType(i)}:${value.size}:".toByteArray());digest.update(value)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    private fun saveEncryptedBackup(context:Context, source:File, name:String) {
        val destination=File(context.noBackupFilesDir,"$name.before-encryption.gcm")
        if(destination.exists()) return
        val original=source.readBytes();val protected=DeviceCipher.encrypt(original,name.toByteArray())
        check(MessageDigest.isEqual(original,DeviceCipher.decrypt(protected,name.toByteArray())))
        destination.outputStream().use { it.write(protected);it.fd.sync() };original.fill(0)
    }
    private fun migrate(context:Context,file:File,previous:File,key:ByteArray) {
        val temporary=File(file.path+".encrypted")
        temporary.delete()
        var digest=""
        SQLiteDatabase.openDatabase(file.path,"",null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY,null).use { old ->
            old.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)",null).use { it.moveToFirst() }
            digest=fingerprint(old)
            old.execSQL("ATTACH DATABASE ? AS encrypted KEY ?", arrayOf(temporary.path,String(key,Charsets.UTF_8)))
            old.rawQuery("SELECT sqlcipher_export('encrypted')",null).use { it.moveToFirst() }
            old.execSQL("PRAGMA encrypted.user_version = ${old.version}")
            old.execSQL("DETACH DATABASE encrypted")
        }
        open(temporary,key).use { check(it.isDatabaseIntegrityOk && fingerprint(it)==digest) { "Database preservation verification failed; original retained." } }
        java.io.RandomAccessFile(temporary,"rw").use { it.fd.sync() }
        saveEncryptedBackup(context,file,file.name)
        check(!previous.exists() && file.renameTo(previous))
        try { check(temporary.renameTo(file)) } catch(e:Exception) { previous.renameTo(file);throw e }
        File(file.path+"-wal").delete();File(file.path+"-shm").delete()
        open(file,key).use { check(fingerprint(it)==digest) }
        File(context.filesDir,"database-encryption-receipt.txt").writeText("Preserved all database table values. SHA-256: $digest\n")
        check(previous.delete())
    }
}
