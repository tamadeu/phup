package br.com.kobbo.phup

import br.com.kobbo.phup.data.AlertSettings
import br.com.kobbo.phup.data.Chat
import br.com.kobbo.phup.data.ChatAlerts
import br.com.kobbo.phup.data.Contact
import br.com.kobbo.phup.data.FOREVER
import br.com.kobbo.phup.ui.muteLabel
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertsTest {
    private val now = 1_800_000_000_000
    private val common = Chat(Contact("bia", "Bia", avatar = null), emptyList(), "")
    private val favorite = common.copy(favorite = true)

    private fun Chat.muted(until: Long) = copy(alerts = ChatAlerts(mutedUntil = until))

    @Test
    fun `sem escolher nada todas avisam`() {
        assertTrue(AlertSettings().allows(common, now))
        assertTrue(AlertSettings().rings(common, now))
    }

    @Test
    fun `silenciar vale ate a hora marcada e tambem para favoritos`() {
        for (settings in listOf(AlertSettings(), AlertSettings(onlyFavorites = true))) {
            assertFalse(settings.allows(favorite.muted(now + 1), now))
            assertFalse(settings.allows(favorite.muted(FOREVER), now))
            assertTrue(settings.allows(favorite.muted(now), now))
        }
        assertTrue(AlertSettings().rings(common.muted(FOREVER), now))
        val group = common.copy(contact = Contact("praia", "Praia", avatar = null, isGroup = true))
        assertTrue(AlertSettings().rings(group, now))
        assertFalse(AlertSettings().rings(group.muted(FOREVER), now))
    }

    @Test
    fun `so os favoritos avisam e as chamadas dos outros tocam a menos que a pessoa nao queira`() {
        val only = AlertSettings(onlyFavorites = true)
        assertTrue(only.allows(favorite, now))
        assertFalse(only.allows(common, now))
        assertTrue(only.rings(common, now))
        assertFalse(only.copy(quietCalls = true).rings(common, now))
        assertTrue(only.copy(quietCalls = true).rings(favorite, now))
        assertTrue(AlertSettings(quietCalls = true).rings(common, now))
    }

    @Test
    fun `conta ate quando esta silenciada`() {
        assertEquals("Sempre", muteLabel(FOREVER, now))
        assertTrue(muteLabel(now + 8.hours.inWholeMilliseconds, now).matches(Regex("Até \\d\\d:\\d\\d")))
        assertTrue(muteLabel(now + 7.days.inWholeMilliseconds, now).matches(Regex("Até \\d\\d/\\d\\d")))
    }
}
