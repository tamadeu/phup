@file:OptIn(ExperimentalForeignApi::class)

package br.com.kobbo.phup.data

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import phup.sqlite.SQLITE_BLOB
import phup.sqlite.SQLITE_DONE
import phup.sqlite.SQLITE_NULL
import phup.sqlite.SQLITE_OK
import phup.sqlite.SQLITE_OPEN_CREATE
import phup.sqlite.SQLITE_OPEN_FULLMUTEX
import phup.sqlite.SQLITE_OPEN_READWRITE
import phup.sqlite.SQLITE_ROW
import phup.sqlite.SQLITE_TRANSIENT
import phup.sqlite.sqlite3
import phup.sqlite.sqlite3_bind_blob
import phup.sqlite.sqlite3_bind_int64
import phup.sqlite.sqlite3_bind_null
import phup.sqlite.sqlite3_bind_text
import phup.sqlite.sqlite3_bind_zeroblob
import phup.sqlite.sqlite3_busy_timeout
import phup.sqlite.sqlite3_close_v2
import phup.sqlite.sqlite3_column_blob
import phup.sqlite.sqlite3_column_bytes
import phup.sqlite.sqlite3_column_int64
import phup.sqlite.sqlite3_column_text
import phup.sqlite.sqlite3_column_type
import phup.sqlite.sqlite3_errcode
import phup.sqlite.sqlite3_finalize
import phup.sqlite.sqlite3_open_v2
import phup.sqlite.sqlite3_prepare_v2
import phup.sqlite.sqlite3_step
import phup.sqlite.sqlite3_stmt

/** O SQLite do iPhone, aberto até o app fechar. Os erros levam só o número dele, nunca o conteúdo. */
class SqliteDatabase(path: String) : Database {
    private val turn = Turn()
    private val db: CPointer<sqlite3> = memScoped {
        val opened = alloc<CPointerVar<sqlite3>>()
        val flags = SQLITE_OPEN_READWRITE or SQLITE_OPEN_CREATE or SQLITE_OPEN_FULLMUTEX
        val result = sqlite3_open_v2(path, opened.ptr, flags, null)
        if (result != SQLITE_OK) {
            sqlite3_close_v2(opened.value)
            error("o banco não abre: $result")
        }
        opened.value!!
    }

    init {
        // A extensão de avisos abre o mesmo banco: quem chega depois espera a vez.
        sqlite3_busy_timeout(db, 5_000)
        read("PRAGMA journal_mode = WAL") {}
        run("PRAGMA synchronous = FULL")
        // Sem isto, o iPhone confirma a gravação antes de ela chegar ao disco.
        read("PRAGMA fullfsync = 1") {}
        read("PRAGMA checkpoint_fullfsync = 1") {}
        val version = read("PRAGMA user_version") { it.number(0)!!.toInt() }.single()
        if (version < ChatTables.VERSION) {
            transaction {
                (if (version == 0) ChatTables.create else ChatTables.upgrade(version)).forEach { run(it) }
                run("PRAGMA user_version = ${ChatTables.VERSION}")
            }
        }
    }

    override fun run(command: String, vararg values: Any?) = statement(command) { statement ->
        values.forEachIndexed { index, value ->
            val at = index + 1
            val result = when (value) {
                null -> sqlite3_bind_null(statement, at)
                is String -> sqlite3_bind_text(statement, at, value, -1, SQLITE_TRANSIENT)
                is Long -> sqlite3_bind_int64(statement, at, value)
                is ByteArray ->
                    if (value.isEmpty()) {
                        sqlite3_bind_zeroblob(statement, at, 0)
                    } else {
                        value.usePinned { sqlite3_bind_blob(statement, at, it.addressOf(0), value.size, SQLITE_TRANSIENT) }
                    }
                else -> error("tipo sem uso no banco")
            }
            check(result == SQLITE_OK) { "o banco recusou um valor: $result" }
        }
        val result = sqlite3_step(statement)
        check(result == SQLITE_DONE) { "o banco não gravou: $result" }
    }

    override fun <T> read(query: String, row: (Database.Row) -> T): List<T> = statement(query) { statement ->
        val current = StatementRow(statement)
        buildList {
            while (true) {
                val result = sqlite3_step(statement)
                if (result == SQLITE_DONE) break
                check(result == SQLITE_ROW) { "o banco não leu: $result" }
                add(row(current))
            }
        }
    }

    override fun transaction(block: () -> Unit) = turn.hold {
        run("BEGIN IMMEDIATE")
        try {
            block()
            run("COMMIT")
        } catch (e: Throwable) {
            // Alguns erros já desfazem tudo sozinhos, e aí não há o que desfazer.
            runCatching { run("ROLLBACK") }
            throw e
        }
    }

    private inline fun <T> statement(command: String, use: (CPointer<sqlite3_stmt>) -> T): T = turn.hold {
        val statement = memScoped {
            val prepared = alloc<CPointerVar<sqlite3_stmt>>()
            sqlite3_prepare_v2(db, command, -1, prepared.ptr, null)
            prepared.value ?: error("o banco recusou o comando: ${sqlite3_errcode(db)}")
        }
        try {
            use(statement)
        } finally {
            sqlite3_finalize(statement)
        }
    }

    private class StatementRow(private val statement: CPointer<sqlite3_stmt>) : Database.Row {
        private fun type(column: Int) = sqlite3_column_type(statement, column)

        override fun text(column: Int): String? =
            if (type(column) == SQLITE_NULL) null else sqlite3_column_text(statement, column)?.reinterpret<kotlinx.cinterop.ByteVar>()?.toKString()

        override fun number(column: Int): Long? = if (type(column) == SQLITE_NULL) null else sqlite3_column_int64(statement, column)

        override fun bytes(column: Int): ByteArray? = when {
            type(column) != SQLITE_BLOB -> null
            else -> sqlite3_column_blob(statement, column)?.readBytes(sqlite3_column_bytes(statement, column)) ?: ByteArray(0)
        }
    }
}
