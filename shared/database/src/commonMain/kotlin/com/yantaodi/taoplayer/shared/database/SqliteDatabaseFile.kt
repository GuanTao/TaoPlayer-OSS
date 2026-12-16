/*
 * Copyright 2026 Yantao Digital Intelligence Inc
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.yantaodi.taoplayer.shared.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One SQLite file in WAL mode on the `androidx.sqlite` driver API, opened like the framework's
 * `SQLiteOpenHelper`: `PRAGMA user_version` holds the schema version, and the first use creates,
 * upgrades or downgrades the schema in one exclusive transaction.
 *
 * Two connections, like the framework's WAL pool: one writer (schema setup, every write and
 * transaction) and one reader, so reads are not queued behind a long scan transaction. Each
 * connection is used by one coroutine at a time.
 *
 * Every database of the app derives from this, so they all open, lock and upgrade the same way:
 * the open [TaoMediaDatabase] and, in the full version, the closed smart library database.
 */
abstract class SqliteDatabaseFile(
    private val driver: SQLiteDriver,
    /** Absolute path of the database file. */
    private val path: String,
    /** Schema version written to `user_version`. */
    private val version: Int
) {
    private val writerLock = Mutex()
    private val readerLock = Mutex()
    private var writer: SQLiteConnection? = null
    private var reader: SQLiteConnection? = null

    /** Creates the schema of a new file (`user_version` 0). Runs inside the schema transaction. */
    protected abstract fun onCreate(db: SQLiteConnection)

    /** From [oldVersion] (below the current version) to the current one, inside the schema transaction. */
    protected abstract fun onUpgrade(db: SQLiteConnection, oldVersion: Int)

    /**
     * The file has a newer schema (an older APK reinstalled over a newer one). Runs inside the schema
     * transaction. `SQLiteOpenHelper`'s default throws, which would make every launch fail; rebuild instead.
     */
    protected abstract fun onDowngrade(db: SQLiteConnection)

    /** After WAL is set and before the schema transaction, with the file's [currentVersion]. */
    protected open fun beforeSchema(db: SQLiteConnection, currentVersion: Int) = Unit

    /** After the schema transaction committed (or was not needed); outside of any transaction. */
    protected open fun afterSchema(db: SQLiteConnection) = Unit

    protected suspend fun <T> write(block: (SQLiteConnection) -> T): T = withContext(Dispatchers.IO) {
        writerLock.withLock { block(writerConnection()) }
    }

    protected suspend fun <T> read(block: (SQLiteConnection) -> T): T = withContext(Dispatchers.IO) {
        // The schema must exist (created / upgraded by the writer) before the reader opens
        val needsSetup = readerLock.withLock { reader == null }
        if (needsSetup) writerLock.withLock { writerConnection() }
        readerLock.withLock {
            val c = reader ?: driver.open(path).also { reader = it }
            block(c)
        }
    }

    /** Opens the writer on first use: WAL, then create / upgrade / downgrade like SQLiteOpenHelper. */
    private fun writerConnection(): SQLiteConnection {
        writer?.let { return it }
        val c = driver.open(path)
        try {
            // onConfigure(): enableWriteAheadLogging(). The framework then uses synchronous=NORMAL
            // (config db_wal_sync_mode); set both explicitly, outside of a transaction.
            c.prepare("PRAGMA journal_mode=WAL").use { it.step() }
            c.execSQL("PRAGMA synchronous=NORMAL")
            val current = c.prepare("PRAGMA user_version").use { if (it.step()) it.getLong(0).toInt() else 0 }
            beforeSchema(c, current)
            if (current != version) {
                c.transaction {
                    when {
                        current == 0 -> onCreate(c)
                        current > version -> onDowngrade(c)
                        else -> onUpgrade(c, current)
                    }
                    c.execSQL("PRAGMA user_version = $version")
                }
            }
            afterSchema(c)
        } catch (t: Throwable) {
            runCatching { c.close() }
            throw t
        }
        writer = c
        return c
    }

    /** Closes both connections (tests; the app keeps its databases open for the process lifetime). */
    fun close() = runBlocking {
        readerLock.withLock { reader?.close(); reader = null }
        writerLock.withLock { writer?.close(); writer = null }
    }
}

/** Like SQLiteDatabase.beginTransaction() (exclusive) / setTransactionSuccessful / endTransaction. */
inline fun <T> SQLiteConnection.transaction(block: () -> T): T {
    execSQL("BEGIN EXCLUSIVE TRANSACTION")
    val result = try {
        block()
    } catch (t: Throwable) {
        runCatching { execSQL("ROLLBACK TRANSACTION") }
        throw t
    }
    execSQL("COMMIT TRANSACTION")
    return result
}

fun SQLiteConnection.hasColumn(table: String, column: String): Boolean =
    prepare("PRAGMA table_info($table)").use { st ->
        val nameIdx = st.columnIndex("name")
        while (st.step()) if (st.getText(nameIdx) == column) return true
        false
    }

/** Whether [schema] (`main` or an attached database's name) has a table [table]. */
fun SQLiteConnection.hasTable(table: String, schema: String = "main"): Boolean =
    prepare("SELECT 1 FROM $schema.sqlite_master WHERE type = 'table' AND name = ?").use { st ->
        st.bindText(1, table)
        st.step()
    }

fun SQLiteStatement.columnIndex(name: String): Int {
    val i = getColumnNames().indexOf(name)
    require(i >= 0) { "column '$name' does not exist" }
    return i
}

fun SQLiteStatement.textOrNull(index: Int): String? = if (isNull(index)) null else getText(index)
fun SQLiteStatement.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
fun SQLiteStatement.intOrNull(index: Int): Int? = if (isNull(index)) null else getLong(index).toInt()

fun SQLiteStatement.bindTextOrNull(index: Int, value: String?) {
    if (value != null) bindText(index, value) else bindNull(index)
}

fun SQLiteStatement.bindLongOrNull(index: Int, value: Long?) {
    if (value != null) bindLong(index, value) else bindNull(index)
}
