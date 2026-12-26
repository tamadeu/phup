package br.com.kobbo.phup.data

/** Cada parte tem um id próprio, que quem recebe calcula sozinho. */
fun StoredFile.partId(index: Int): String = if (index == 0) id else idFromName("$id/$index")
