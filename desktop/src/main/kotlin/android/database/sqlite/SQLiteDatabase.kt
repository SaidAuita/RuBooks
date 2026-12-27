package android.database.sqlite

import android.content.Context
import android.database.Cursor
import org.sqlite.SQLiteConfig
import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement
import java.sql.Types

open class SQLiteException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)

class SQLiteStatement internal constructor(
    private val db: SQLiteDatabase,
    private val sql: String,
) : Closeable {
    private val bindings = HashMap<Int, Any?>()

    fun clearBindings() {
        bindings.clear()
    }

    fun bindNull(index: Int) {
        bindings[index] = null
    }

    fun bindLong(index: Int, value: Long) {
        bindings[index] = value
    }

    fun bindDouble(index: Int, value: Double) {
        bindings[index] = value
    }

    fun bindString(index: Int, value: String?) {
        bindings[index] = value
    }

    fun bindBlob(index: Int, value: ByteArray?) {
        bindings[index] = value
    }

    fun execute() {
        db.withConnection { conn ->
            conn.prepareStatement(sql).use { ps ->
                applyBindings(ps)
                ps.execute()
            }
        }
    }

    fun executeUpdateDelete(): Int = db.withConnection { conn ->
        conn.prepareStatement(sql).use { ps ->
            applyBindings(ps)
            ps.executeUpdate()
        }
    }

    fun executeInsert(): Long = db.withConnection { conn ->
        conn.prepareStatement(sql).use { ps ->
            applyBindings(ps)
            val changed = ps.executeUpdate()
            if (changed <= 0) return@withConnection -1L
            conn.createStatement().use { st ->
                st.executeQuery("SELECT last_insert_rowid()").use { rs ->
                    if (rs.next()) rs.getLong(1) else -1L
                }
            }
        }
    }

    fun simpleQueryForLong(): Long = db.withConnection { conn ->
        conn.prepareStatement(sql).use { ps ->
            applyBindings(ps)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.getLong(1) else 0L
            }
        }
    }

    fun simpleQueryForString(): String? = db.withConnection { conn ->
        conn.prepareStatement(sql).use { ps ->
            applyBindings(ps)
            ps.executeQuery().use { rs ->
                if (rs.next()) rs.getString(1) else null
            }
        }
    }

    private fun applyBindings(ps: PreparedStatement) {
        val metaCount = runCatching { ps.parameterMetaData.parameterCount }.getOrDefault(bindings.keys.maxOrNull() ?: 0)
        val maxIdx = maxOf(metaCount, bindings.keys.maxOrNull() ?: 0)
        for (i in 1..maxIdx) {
            when (val v = bindings[i]) {
                null -> ps.setNull(i, Types.NULL)
                is Long -> ps.setLong(i, v)
                is Int -> ps.setInt(i, v)
                is Double -> ps.setDouble(i, v)
                is Float -> ps.setFloat(i, v)
                is String -> ps.setString(i, v)
                is ByteArray -> ps.setBytes(i, v)
                else -> ps.setObject(i, v)
            }
        }
    }

    override fun close() {
        bindings.clear()
    }
}

private class JdbcMaterializedCursor(
    private val columnNamesArr: Array<String>,
    private val rows: List<Array<Any?>>,
) : Cursor {
    private val colIndexByLower = HashMap<String, Int>(columnNamesArr.size * 2).apply {
        columnNamesArr.forEachIndexed { idx, name ->
            putIfAbsent(name.lowercase(), idx)
            val short = name.substringAfterLast('.')
            putIfAbsent(short.lowercase(), idx)
        }
    }
    private var pos: Int = -1

    override val count: Int get() = rows.size
    override val columnCount: Int get() = columnNamesArr.size

    override fun moveToFirst(): Boolean {
        if (rows.isEmpty()) {
            pos = -1
            return false
        }
        pos = 0
        return true
    }

    override fun moveToNext(): Boolean {
        val next = pos + 1
        if (next in rows.indices) {
            pos = next
            return true
        }
        pos = rows.size
        return false
    }

    private fun valueAt(columnIndex: Int): Any? {
        if (pos !in rows.indices) return null
        val row = rows[pos]
        if (columnIndex !in row.indices) return null
        return row[columnIndex]
    }

    override fun isNull(columnIndex: Int): Boolean = valueAt(columnIndex) == null

    override fun getString(columnIndex: Int): String = when (val v = valueAt(columnIndex)) {
        null -> ""
        is String -> v
        is ByteArray -> String(v, Charsets.UTF_8)
        else -> v.toString()
    }

    override fun getLong(columnIndex: Int): Long = when (val v = valueAt(columnIndex)) {
        null -> 0L
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }

    override fun getInt(columnIndex: Int): Int = getLong(columnIndex).toInt()

    override fun getDouble(columnIndex: Int): Double = when (val v = valueAt(columnIndex)) {
        null -> 0.0
        is Number -> v.toDouble()
        is String -> v.trim().toDoubleOrNull() ?: 0.0
        else -> 0.0
    }

    override fun getFloat(columnIndex: Int): Float = getDouble(columnIndex).toFloat()

    override fun getBlob(columnIndex: Int): ByteArray? = when (val v = valueAt(columnIndex)) {
        null -> null
        is ByteArray -> v
        is String -> v.toByteArray(Charsets.UTF_8)
        else -> null
    }

    override fun getColumnIndex(columnName: String): Int =
        colIndexByLower[columnName.lowercase()] ?: -1

    override fun getColumnNames(): Array<String> = columnNamesArr.copyOf()

    override fun close() {
        pos = rows.size
    }
}

class SQLiteDatabase private constructor(
    val path: String,
    private val conn: Connection,
    private val readOnly: Boolean,
) : Closeable {
    interface CursorFactory

    private val lock = Any()
    private var txDepth: Int = 0
    private var txSuccess: Boolean = false
    @Volatile
    private var closed: Boolean = false

    val isOpen: Boolean
        get() = !closed && runCatching { !conn.isClosed }.getOrDefault(false)

    internal fun <T> withConnection(block: (Connection) -> T): T = synchronized(lock) {
        if (closed) throw SQLiteException("SQLiteDatabase is closed: $path")
        try {
            block(conn)
        } catch (t: Throwable) {
            if (t is SQLiteException) throw t
            throw SQLiteException("SQLite error on $path: ${t.message}", t)
        }
    }

    fun rawQuery(sql: String, selectionArgs: Array<out String?>?): Cursor = withConnection { c ->
        if (selectionArgs.isNullOrEmpty()) {
            c.createStatement().use { st ->
                st.executeQuery(sql).use { rs -> materializeResultSet(rs) }
            }
        } else {
            c.prepareStatement(sql).use { ps ->
                selectionArgs.forEachIndexed { idx, arg ->
                    if (arg == null) ps.setNull(idx + 1, Types.NULL) else ps.setString(idx + 1, arg)
                }
                ps.executeQuery().use { rs -> materializeResultSet(rs) }
            }
        }
    }

    fun execSQL(sql: String) {
        withConnection { c ->
            c.createStatement().use { st ->
                st.execute(sql)
            }
        }
    }

    fun execSQL(sql: String, bindArgs: Array<out Any?>) {
        withConnection { c ->
            c.prepareStatement(sql).use { ps ->
                bindArgs.forEachIndexed { idx, v ->
                    val i = idx + 1
                    when (v) {
                        null -> ps.setNull(i, Types.NULL)
                        is Long -> ps.setLong(i, v)
                        is Int -> ps.setInt(i, v)
                        is Double -> ps.setDouble(i, v)
                        is Float -> ps.setFloat(i, v)
                        is String -> ps.setString(i, v)
                        is ByteArray -> ps.setBytes(i, v)
                        else -> ps.setObject(i, v)
                    }
                }
                ps.execute()
            }
        }
    }

    fun compileStatement(sql: String): SQLiteStatement = SQLiteStatement(this, sql)

    fun delete(table: String, whereClause: String?, whereArgs: Array<out String?>?): Int = withConnection { c ->
        val sql = if (whereClause.isNullOrBlank()) {
            "DELETE FROM $table"
        } else {
            "DELETE FROM $table WHERE $whereClause"
        }
        c.prepareStatement(sql).use { ps ->
            whereArgs?.forEachIndexed { idx, arg ->
                if (arg == null) ps.setNull(idx + 1, Types.NULL) else ps.setString(idx + 1, arg)
            }
            ps.executeUpdate()
        }
    }

    fun update(
        table: String,
        values: android.content.ContentValues,
        whereClause: String?,
        whereArgs: Array<out String?>?,
    ): Int = withConnection { c ->
        if (values.isEmpty()) return@withConnection 0
        val entries = values.entries().toList()
        val setClause = entries.joinToString(", ") { "${it.key} = ?" }
        val sql = if (whereClause.isNullOrBlank()) {
            "UPDATE $table SET $setClause"
        } else {
            "UPDATE $table SET $setClause WHERE $whereClause"
        }
        c.prepareStatement(sql).use { ps ->
            var paramIdx = 1
            for ((_, v) in entries) {
                when (v) {
                    null -> ps.setNull(paramIdx++, Types.NULL)
                    is Long -> ps.setLong(paramIdx++, v)
                    is Int -> ps.setInt(paramIdx++, v)
                    is Double -> ps.setDouble(paramIdx++, v)
                    is Float -> ps.setFloat(paramIdx++, v)
                    is String -> ps.setString(paramIdx++, v)
                    is ByteArray -> ps.setBytes(paramIdx++, v)
                    is Boolean -> ps.setInt(paramIdx++, if (v) 1 else 0)
                    else -> ps.setObject(paramIdx++, v)
                }
            }
            whereArgs?.forEach { arg ->
                if (arg == null) ps.setNull(paramIdx++, Types.NULL) else ps.setString(paramIdx++, arg)
            }
            ps.executeUpdate()
        }
    }

    fun insert(table: String, nullColumnHack: String?, values: android.content.ContentValues): Long =
        insertWithOnConflict(table, nullColumnHack, values, CONFLICT_NONE)

    fun insertWithOnConflict(
        table: String,
        nullColumnHack: String?,
        values: android.content.ContentValues,
        conflictAlgorithm: Int,
    ): Long = withConnection { c ->
        val entries = values.entries().toList()
        if (entries.isEmpty()) return@withConnection -1L
        val verb = when (conflictAlgorithm) {
            CONFLICT_REPLACE -> "INSERT OR REPLACE"
            CONFLICT_IGNORE -> "INSERT OR IGNORE"
            CONFLICT_ABORT -> "INSERT OR ABORT"
            CONFLICT_FAIL -> "INSERT OR FAIL"
            CONFLICT_ROLLBACK -> "INSERT OR ROLLBACK"
            else -> "INSERT"
        }
        val cols = entries.joinToString(", ") { it.key }
        val placeholders = entries.joinToString(", ") { "?" }
        val sql = "$verb INTO $table ($cols) VALUES ($placeholders)"
        runCatching {
            c.prepareStatement(sql).use { ps ->
                entries.forEachIndexed { idx, (_, v) ->
                    val i = idx + 1
                    when (v) {
                        null -> ps.setNull(i, Types.NULL)
                        is Long -> ps.setLong(i, v)
                        is Int -> ps.setInt(i, v)
                        is Double -> ps.setDouble(i, v)
                        is Float -> ps.setFloat(i, v)
                        is String -> ps.setString(i, v)
                        is ByteArray -> ps.setBytes(i, v)
                        is Boolean -> ps.setInt(i, if (v) 1 else 0)
                        else -> ps.setObject(i, v)
                    }
                }
                val changed = ps.executeUpdate()
                if (changed <= 0) return@use -1L
                c.createStatement().use { st ->
                    st.executeQuery("SELECT last_insert_rowid()").use { rs ->
                        if (rs.next()) rs.getLong(1) else -1L
                    }
                }
            }
        }.getOrDefault(-1L)
    }

    fun beginTransaction() {
        withConnection { c ->
            if (txDepth == 0) {
                txSuccess = false
                c.autoCommit = false
            }
            txDepth++
        }
    }

    fun setTransactionSuccessful() {
        synchronized(lock) {
            if (txDepth > 0) {
                txSuccess = true
            }
        }
    }

    fun endTransaction() {
        withConnection { c ->
            if (txDepth <= 0) return@withConnection
            txDepth--
            if (txDepth == 0) {
                try {
                    if (txSuccess) {
                        c.commit()
                    } else {
                        runCatching { c.rollback() }
                    }
                } finally {
                    txSuccess = false
                    runCatching { c.autoCommit = true }
                }
            }
        }
    }

    fun inTransaction(): Boolean = synchronized(lock) { txDepth > 0 }

    var version: Int
        get() = rawQuery("PRAGMA user_version", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        set(value) {
            execSQL("PRAGMA user_version = $value")
        }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            if (txDepth > 0) {
                txDepth = 0
                runCatching { conn.rollback() }
            }
            runCatching { conn.close() }
        }
    }

    private fun materializeResultSet(rs: ResultSet): Cursor {
        val meta = rs.metaData
        val colCount = meta.columnCount
        val names = Array(colCount) { idx ->
            meta.getColumnLabel(idx + 1)?.takeIf { it.isNotEmpty() } ?: meta.getColumnName(idx + 1).orEmpty()
        }
        val rows = ArrayList<Array<Any?>>()
        while (rs.next()) {
            val row = arrayOfNulls<Any>(colCount)
            for (i in 1..colCount) {
                row[i - 1] = when (meta.getColumnType(i)) {
                    Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY -> rs.getBytes(i)
                    else -> rs.getObject(i)
                }
            }
            rows.add(row)
        }
        return JdbcMaterializedCursor(names, rows)
    }

    companion object {
        const val OPEN_READWRITE: Int = 0x00000000
        const val OPEN_READONLY: Int = 0x00000001
        const val CREATE_IF_NECESSARY: Int = 0x10000000
        const val NO_LOCALIZED_COLLATORS: Int = 0x00000010

        const val CONFLICT_NONE: Int = 0
        const val CONFLICT_ROLLBACK: Int = 1
        const val CONFLICT_ABORT: Int = 2
        const val CONFLICT_FAIL: Int = 3
        const val CONFLICT_IGNORE: Int = 4
        const val CONFLICT_REPLACE: Int = 5

        init {
            Class.forName("org.sqlite.JDBC")
        }

        @JvmStatic
        fun openDatabase(
            path: String,
            factory: CursorFactory?,
            flags: Int,
        ): SQLiteDatabase {
            val file = File(path)
            val isRo = (flags and OPEN_READONLY) != 0
            val createIfNeeded = !isRo && ((flags and CREATE_IF_NECESSARY) != 0 || !file.exists())
            if (isRo && !file.exists()) {
                throw SQLiteException("Database file does not exist: $path")
            }
            if (!isRo) {
                file.parentFile?.mkdirs()
            }
            val cfg = SQLiteConfig().apply {
                setReadOnly(isRo)
                busyTimeout = 15_000
                if (!isRo) {
                    setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
                }
            }
            val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", cfg.toProperties())
            conn.autoCommit = true
            if (!isRo && createIfNeeded) {
                runCatching {
                    conn.createStatement().use { st ->
                        st.execute("PRAGMA journal_mode=WAL")
                    }
                }
            }
            // Поддержка Unicode UPPER/LOWER для кириллицы (например, 'МБ'/'ГБ')
            runCatching {
                org.sqlite.Function.create(
                    conn,
                    "UPPER",
                    object : org.sqlite.Function() {
                        override fun xFunc() {
                            if (args() < 1 || value_text(0) == null) {
                                result(null as String?)
                            } else {
                                result(value_text(0).uppercase())
                            }
                        }
                    },
                )
                org.sqlite.Function.create(
                    conn,
                    "LOWER",
                    object : org.sqlite.Function() {
                        override fun xFunc() {
                            if (args() < 1 || value_text(0) == null) {
                                result(null as String?)
                            } else {
                                result(value_text(0).lowercase())
                            }
                        }
                    },
                )
            }
            return SQLiteDatabase(file.absolutePath, conn, isRo)
        }

        @JvmStatic
        fun openOrCreateDatabase(
            file: File,
            factory: CursorFactory?,
        ): SQLiteDatabase = openDatabase(file.absolutePath, factory, OPEN_READWRITE or CREATE_IF_NECESSARY)

        @JvmStatic
        fun openOrCreateDatabase(
            path: String,
            factory: CursorFactory?,
        ): SQLiteDatabase = openDatabase(path, factory, OPEN_READWRITE or CREATE_IF_NECESSARY)
    }
}

abstract class SQLiteOpenHelper(
    private val context: Context,
    private val name: String?,
    private val factory: SQLiteDatabase.CursorFactory?,
    private val newVersion: Int,
) : Closeable {
    private val helperLock = Any()
    private var cachedDb: SQLiteDatabase? = null

    val writableDatabase: SQLiteDatabase
        get() = getDatabaseLocked()

    val readableDatabase: SQLiteDatabase
        get() = getDatabaseLocked()

    private fun getDatabaseLocked(): SQLiteDatabase = synchronized(helperLock) {
        val existing = cachedDb
        if (existing != null && existing.isOpen) return existing

        val dbFile = if (name.isNullOrBlank() || name == ":memory:") {
            File(context.cacheDir, "in_memory_${System.nanoTime()}.db")
        } else {
            context.getDatabasePath(name)
        }
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, factory)
        onConfigure(db)
        val curVer = db.version
        if (curVer != newVersion) {
            db.beginTransaction()
            try {
                if (curVer == 0) {
                    onCreate(db)
                } else if (curVer < newVersion) {
                    onUpgrade(db, curVer, newVersion)
                } else {
                    onDowngrade(db, curVer, newVersion)
                }
                db.version = newVersion
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        onOpen(db)
        cachedDb = db
        db
    }

    open fun onConfigure(db: SQLiteDatabase) {}
    abstract fun onCreate(db: SQLiteDatabase)
    abstract fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int)
    open fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    open fun onOpen(db: SQLiteDatabase) {}

    override fun close() {
        synchronized(helperLock) {
            runCatching { cachedDb?.close() }
            cachedDb = null
        }
    }
}
