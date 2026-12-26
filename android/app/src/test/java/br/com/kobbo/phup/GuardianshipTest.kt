package br.com.kobbo.phup

import br.com.kobbo.phup.data.ApiException
import br.com.kobbo.phup.data.ApprovalDto
import br.com.kobbo.phup.data.GuardianApi
import br.com.kobbo.phup.data.GuardianCodeDto
import br.com.kobbo.phup.data.GuardianState
import br.com.kobbo.phup.data.GuardianStatusDto
import br.com.kobbo.phup.data.Guardianship
import br.com.kobbo.phup.data.UserDto
import br.com.kobbo.phup.data.WardDto
import br.com.kobbo.phup.data.asGuardianCode
import br.com.kobbo.phup.data.origin
import br.com.kobbo.phup.data.title
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeGuardianApi(var status: GuardianStatusDto) : GuardianApi {
    var failure: ApiException? = null
    var approvals = listOf(ApprovalDto("p", "pending", false, listOf(UserDto("b", "beto", "Beto Reis")), "b"))

    override suspend fun guardian() = failure?.let { throw it } ?: status

    override suspend fun sendDocument(front: ByteArray, back: ByteArray?) {
        if (status.verified) throw ApiException(409, "already_verified", "")
        status = status.copy(verified = true, adult = true)
    }

    override suspend fun guardianCode() = GuardianCodeDto("ABCD2345", 900)

    override suspend fun leaveGuardian() {
        status = status.copy(guardian = null)
    }

    override suspend fun wards(): List<WardDto> {
        check(status.adult)
        return listOf(WardDto("l", "leo", "Leo", approvals.count { it.pending }))
    }

    override suspend fun addWard(code: String) = Unit

    override suspend fun removeWard(id: String) = Unit

    override suspend fun approvals(wardId: String) = approvals

    override suspend fun decide(wardId: String, approvalId: String, approved: Boolean) {
        approvals = approvals.map { if (it.id == approvalId) it.copy(status = if (approved) "approved" else "refused") else it }
    }
}

class GuardianshipTest {
    @Test
    fun `sem leitura de documentos nada aparece`() = runTest {
        assertFalse(Guardianship(FakeGuardianApi(GuardianStatusDto())).refresh().available)

        val old = FakeGuardianApi(GuardianStatusDto(documents = true)).apply { failure = ApiException(404, "", "") }
        assertFalse(Guardianship(old).refresh().available)
    }

    @Test
    fun `o documento confirma a idade mesmo se a resposta se perdeu`() = runTest {
        val guardianship = Guardianship(FakeGuardianApi(GuardianStatusDto(documents = true)))
        assertTrue(guardianship.refresh().needsDocument)
        repeat(2) { guardianship.sendDocument(byteArrayOf(1), null) }
        val state = guardianship.state.value!!
        assertFalse(state.needsDocument)
        assertTrue(state.status.adult)
    }

    @Test
    fun `decidir atualiza os pedidos`() = runTest {
        val guardianship = Guardianship(FakeGuardianApi(GuardianStatusDto(verified = true, adult = true)))
        val before = guardianship.refresh()
        assertEquals("1 pedido", before.summary)
        guardianship.decide("l", "p", approved = true)
        val after = guardianship.state.value!!
        assertEquals(0, after.pending)
        assertTrue(after.version > before.version)
        assertTrue(guardianship.approvals("l").single().approved)
    }

    @Test
    fun `menor de 16 sem guardiao precisa vincular um`() {
        val status = GuardianStatusDto(verified = true, required = true)
        assertTrue(GuardianState(status).needsGuardian)
        assertEquals("Falta vincular", GuardianState(status).summary)
        val linked = GuardianState(status.copy(guardian = UserDto("m", "mae", "Marta")))
        assertFalse(linked.needsGuardian)
        assertEquals("Marta", linked.summary)
    }

    @Test
    fun `conta de quem e o pedido`() {
        val leo = WardDto("l", "leo", "Leo")
        val people = listOf("Ana Sá", "Beto Reis", "Caio", "Duda", "Eva").map { UserDto(it, null, it) }
        val contact = ApprovalDto("p", "pending", false, people.take(1), "l")
        assertEquals("Ana Sá", contact.title())
        assertEquals("Pedido de Leo", contact.origin(leo))
        val group = ApprovalDto("g", "pending", true, people, "Caio")
        assertEquals("Grupo com Ana, Beto, Caio e mais 2", group.title())
        assertEquals("Pedido de Caio", group.origin(leo))
        assertEquals("Grupo com Ana e Beto", group.copy(people = people.take(2)).title())
        assertEquals("ABCD 2345", "ABCD2345".asGuardianCode())
    }
}
