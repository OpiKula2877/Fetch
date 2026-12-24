package com.fetch.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import org.sqlite.mc.SQLiteMCSqlCipherConfig
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Types

/** Lets Room read and write databases locked the way SQLCipher 4 locks them on the phone, so backups fit both. */
class CipherDriver(private val key: ByteArray) : SQLiteDriver {
    override fun open(fileName: String): SQLiteConnection {
        File(fileName).absoluteFile.parentFile?.mkdirs()
        val config = SQLiteMCSqlCipherConfig.getV4Defaults().withHexKey(key).build()
        config.setBusyTimeout(5_000)
        return sql { CipherConnection(config.createConnection("jdbc:sqlite:" + fileName.replace('\\', '/'))) }
    }
}

/** Room tells errors it expects from others by their class, so they have to be its own. */
private inline fun <T> sql(block: () -> T): T = try { block() } catch (e: SQLException) { throw SQLiteException(e.message ?: "Error in the database").apply { initCause(e) } }

private class CipherConnection(private val db: Connection) : SQLiteConnection {
    override fun prepare(sql: String): SQLiteStatement = sql { CipherStatement(db.prepareStatement(sql)) }
    override fun close() = db.close()
}

private class CipherStatement(private val ps: PreparedStatement) : SQLiteStatement {
    private var started = false
    private var rows: ResultSet? = null
    private val meta by lazy { ps.metaData }

    override fun bindBlob(index: Int, value: ByteArray) = ps.setBytes(index, value)
    override fun bindDouble(index: Int, value: Double) = ps.setDouble(index, value)
    override fun bindLong(index: Int, value: Long) = ps.setLong(index, value)
    override fun bindText(index: Int, value: String) = ps.setString(index, value)
    override fun bindNull(index: Int) = ps.setNull(index, Types.NULL)

    private fun at() = rows ?: error("There is no row")
    override fun getBlob(index: Int): ByteArray = at().getBytes(index + 1) ?: ByteArray(0)
    override fun getDouble(index: Int): Double = at().getDouble(index + 1)
    override fun getLong(index: Int): Long = at().getLong(index + 1)
    override fun getText(index: Int): String = at().getString(index + 1).orEmpty()
    override fun isNull(index: Int): Boolean = at().getObject(index + 1) == null
    override fun getColumnCount(): Int = meta?.columnCount ?: 0
    override fun getColumnName(index: Int): String = meta.getColumnLabel(index + 1)
    override fun getColumnType(index: Int): Int = when (at().getObject(index + 1)) {
        null -> 5
        is Int, is Long -> 1
        is Double, is Float -> 2
        is ByteArray -> 4
        else -> 3
    }

    override fun step(): Boolean = sql {
        if (!started) { started = true; if (ps.execute()) rows = ps.resultSet }
        rows?.next() == true
    }

    override fun reset() { rows?.close(); rows = null; started = false }
    override fun clearBindings() = ps.clearParameters()
    override fun close() { rows?.close(); ps.close() }
}
