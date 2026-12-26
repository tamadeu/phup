package br.com.kobbo.phup

import br.com.kobbo.phup.data.Database
import br.com.kobbo.phup.data.SqliteDatabase

fun openDatabase(path: String): Database = SqliteDatabase(path)
