package br.com.kobbo.phup.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class AndroidDatabase(context: Context, fileName: String) : Database {
    private val helper = object : SQLiteOpenHelper(context, fileName, null, ChatTables.VERSION) {
        // Cada mensagem grava algumas vezes. Assim cada gravação espera o disco uma vez só, e mesmo
        // uma queda de energia não faz as chaves voltarem atrás.
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA synchronous = FULL")
        }

        override fun onCreate(db: SQLiteDatabase) = ChatTables.create.forEach(db::execSQL)

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
            ChatTables.upgrade(oldVersion).forEach(db::execSQL)
    }

    override fun run(command: String, vararg values: Any?) {
        helper.writableDatabase.compileStatement(command).use { statement ->
            values.forEachIndexed { index, value ->
                when (value) {
                    null -> statement.bindNull(index + 1)
                    is String -> statement.bindString(index + 1, value)
                    is Long -> statement.bindLong(index + 1, value)
                    is ByteArray -> statement.bindBlob(index + 1, value)
                    else -> error("tipo sem uso no banco")
                }
            }
            statement.executeUpdateDelete()
        }
    }

    override fun <T> read(query: String, row: (Database.Row) -> T): List<T> =
        helper.readableDatabase.rawQuery(query, null).use { cursor ->
            val current = CursorRow(cursor)
            buildList { while (cursor.moveToNext()) add(row(current)) }
        }

    override fun transaction(block: () -> Unit) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private class CursorRow(private val cursor: Cursor) : Database.Row {
        override fun text(column: Int): String? = cursor.getString(column)
        override fun number(column: Int): Long? = if (cursor.isNull(column)) null else cursor.getLong(column)
        override fun bytes(column: Int): ByteArray? = cursor.getBlob(column)
    }
}
