# Temporário: prepara o app de demonstração para as capturas da loja. Só nomes fictícios.
from pathlib import Path
J = Path("android/app/src/main/java/br/com/kobbo/phup")
def sub(file, *pairs):
    p = J / file; t = p.read_text()
    for a, b in pairs:
        assert t.count(a) == 1, (file, a, t.count(a)); t = t.replace(a, b)
    p.write_text(t)
sub("data/FakeChatRepository.kt",
    ("override val demo = true", "override val demo = false"),
    ("override val guardianship = null", "override val guardianship = Guardianship(DemoGuardian())"),
    ('            Chat(serra, listOf(mine("Fechado para o feriado", "20:12")), "Sáb."),\n',
     '            Chat(serra, listOf(mine("Fechado para o feriado", "20:12")), "Sáb."),\n'
     '            Chat(Contact("novo", "Conta desconhecida", null, username = "conta.nova"), listOf(their("Oi, tudo bem?", "09:12")), "Sex."),\n'))
sub("ui/Navigation.kt", ("if (repository.demo) nav.navigate", "if (true) nav.navigate"))
(J / "data/DemoGuardian.kt").write_text('''package br.com.kobbo.phup.data

class DemoGuardian : GuardianApi {
    private val lia = WardDto("lia", "lia", "Lia", 2)
    private fun one(id: String, status: String, user: String, name: String, by: String) =
        ApprovalDto(id, status, false, listOf(UserDto(user, user, name)), by)
    private fun group(id: String, status: String, by: String, vararg names: String) =
        ApprovalDto(id, status, true, names.map { UserDto(it, it.lowercase(), it) }, by)
    override suspend fun guardian() = GuardianStatusDto(verified = true, adult = true, documents = true)
    override suspend fun sendDocument(front: ByteArray, back: ByteArray?) = Unit
    override suspend fun guardianCode() = GuardianCodeDto("K7M2P9XD", 600)
    override suspend fun leaveGuardian() = Unit
    override suspend fun wards() = listOf(lia)
    override suspend fun addWard(code: String) = Unit
    override suspend fun removeWard(id: String) = Unit
    override suspend fun approvals(wardId: String) = listOf(
        one("1", "pending", "theo", "Theo Martins", "theo"),
        group("2", "pending", "lia", "Nina", "Davi", "Alice", "Theo", "Gabi"),
        one("3", "approved", "nina", "Nina Castro", "lia"),
        one("4", "approved", "vera", "Vó Vera", "vera"),
        one("5", "approved", "davi", "Davi Rocha", "lia"),
        one("6", "refused", "conta", "Conta desconhecida", "conta"),
    )
    override suspend fun decide(wardId: String, approvalId: String, approved: Boolean) = Unit
}
''')
