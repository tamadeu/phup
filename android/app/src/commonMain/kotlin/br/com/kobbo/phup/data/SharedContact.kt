package br.com.kobbo.phup.data

import kotlinx.serialization.Serializable

private const val MAX_CONTACT_NAME = 80
private const val MAX_PHONE = 32
private const val MAX_PHONES = 5

/** Um contato da agenda mandado em uma conversa: só o nome e os números que a pessoa escolheu. */
@Serializable
data class SharedContact(val name: String, val phones: List<String>) {
    /**
     * Sem o que não é nome nem número. Os sinais `*` e `#` saem porque formam comandos da operadora,
     * que ninguém espera ao tocar em um contato. `null` se não sobra o que mostrar.
     */
    fun cleaned(): SharedContact? {
        val numbers = phones.map { phone -> phone.filter { it in '0'..'9' || it in "+()-. " }.trim().take(MAX_PHONE) }
            .filter { phone -> phone.any { it in '0'..'9' } }.distinct().take(MAX_PHONES)
        if (numbers.isEmpty()) return null
        return SharedContact(oneLine(name, MAX_CONTACT_NAME).ifEmpty { numbers.first() }, numbers)
    }
}

/** Uma linha só, sem os sinais invisíveis que mudam a ordem das letras na tela. */
fun oneLine(text: String, max: Int): String {
    val clean = text.map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }
        .filterNot { it.category == CharCategory.FORMAT }.joinToString("")
        .split(' ').filter { it.isNotEmpty() }.joinToString(" ")
    if (clean.length <= max) return clean
    // Não corta um emoji no meio.
    return clean.take(max - 1).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }.trimEnd() + "…"
}
