package android.database

import java.io.Closeable

interface Cursor : Closeable {
    val count: Int
    val columnCount: Int
    fun moveToFirst(): Boolean
    fun moveToNext(): Boolean
    fun getString(columnIndex: Int): String
    fun getLong(columnIndex: Int): Long
    fun getInt(columnIndex: Int): Int
    fun getDouble(columnIndex: Int): Double
    fun getFloat(columnIndex: Int): Float
    fun getBlob(columnIndex: Int): ByteArray?
    fun isNull(columnIndex: Int): Boolean
    fun getColumnIndex(columnName: String): Int
    fun getColumnNames(): Array<String>
    override fun close()
}
