package it.timeapp

import android.content.res.Configuration
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as RoboConfig

@RunWith(RobolectricTestRunner::class)
@RoboConfig(sdk = [28])
class BlockMessageTest {
    private val now = ZonedDateTime.parse("2026-01-29T10:30:00+01:00")

    private fun context(language: String) = RuntimeEnvironment.getApplication().let { app ->
        app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        })
    }

    @Test fun sameDecisionUsesTheCurrentLanguage() {
        val block = Block(BlockReason.SESSION, now, now.plusDays(1))
        val messages = mapOf(
            "it" to "La sessione è terminata. Puoi tornare domani alle 10:30.",
            "en" to "Your session has ended. You can come back tomorrow at 10:30.",
            "es" to "La sesión ha terminado. Podrás volver mañana a las 10:30.",
            "fr" to "Votre session est terminée. Vous pourrez revenir demain à 10:30."
        )
        for ((language, message) in messages) {
            assertEquals(language, message, context(language).blockMessage(block))
        }
    }

    @Test fun immediateAndUnavailableRetriesHaveDistinctMessages() {
        val it = context("it")
        assertEquals("La sessione è terminata.", it.blockMessage(Block(BlockReason.SESSION, now, now)))
        assertEquals("Ora non puoi usare quest’app. Controlla le fasce orarie.",
            it.blockMessage(Block(BlockReason.SCHEDULE, now, null)))
        assertEquals("Ora non puoi usare quest’app. Puoi tornare alle 11:30.",
            it.blockMessage(Block(BlockReason.SCHEDULE, now, now.plusHours(1))))
    }

    @Test fun sessionAndDailyMessagesUseTheRightDurationAndLanguage() {
        val rule = Rule(session = 10, daily = 21)
        val session = Block(BlockReason.SESSION, now, now.plusMinutes(5))
        val daily = Block(BlockReason.DAILY, now, now.plusDays(1))
        val minutes = mapOf("it" to "minuti", "en" to "minutes", "es" to "minutos", "fr" to "minutes")
        for ((language, unit) in minutes) {
            val context = context(language)
            val message = context.blockMessage(session, rule)
            assertTrue(message, message.contains("10 $unit"))
            assertTrue(message, message.contains("10:35"))
            assertTrue(context.blockMessage(daily, rule).contains("21 $unit"))
        }
        assertEquals("Hai usato l’app per 1 minuto. È ora di fare una pausa.",
            context("it").blockMessage(session.copy(retryAt = now), Rule(session = 1)))
    }

    @Test fun includesSecondsForShortPausesAndDatesForLaterDays() {
        val pause = Block(BlockReason.PAUSE, now, now.plusSeconds(5))
        val group = Block(BlockReason.GROUP, now, now.plusDays(2), "Social 50%")
        for (language in listOf("it", "en", "es", "fr")) {
            val context = context(language)
            assertTrue(context.blockMessage(pause).contains("10:30:05"))
            val message = context.blockMessage(group)
            assertTrue(message, message.contains("Social 50%"))
            assertTrue(message, message.contains("31"))
            assertTrue(message, message.contains("10:30"))
        }
    }

    @Test fun groupReasonsNameTheGroupAndNeverDisplayTheIndividualSessionLength() {
        for (language in listOf("it", "en", "es", "fr")) {
            val ui = context(language)
            val reasons = listOf(BlockReason.OPENS, BlockReason.SESSION, BlockReason.PAUSE, BlockReason.SCHEDULE)
            val messages = reasons.map {
                ui.blockMessage(Block(it, now, now.plusDays(1), "Social 50%"), Rule(session = 123))
            }
            assertEquals(4, messages.distinct().size)
            for (message in messages) {
                assertTrue(message, message.contains("Social 50%"))
                assertTrue(message, !message.contains("123"))
            }
        }
    }

    @Test fun focusEndsWithoutPromisingThatAnotherLimitWillAllowAccess() {
        val block = Block(BlockReason.FOCUS, now, now.plusSeconds(5))
        val today = mapOf(
            "it" to "Focus fino alle 10:30:05", "en" to "Focus until 10:30:05",
            "es" to "Focus hasta las 10:30:05", "fr" to "Focus jusqu’à 10:30:05"
        )
        for ((language, label) in today) {
            val ui = context(language)
            assertEquals(label, ui.retryLabel(block))
            assertEquals(null, ui.retryLabel(block.copy(retryAt = now)))
            val tomorrow = block.copy(retryAt = now.plusDays(1))
            val later = block.copy(retryAt = now.plusDays(2))
            val week = block.copy(retryAt = null)
            assertEquals(ui.getString(R.string.focus_until_tomorrow, "10:30"), ui.retryLabel(tomorrow))
            val date = requireNotNull(ui.retryLabel(later))
            assertTrue(date, date.contains("Focus") && date.contains("31") && date.contains("10:30"))
            assertEquals(ui.getString(R.string.focus_all_week), ui.retryLabel(week))
            for (event in listOf(block, tomorrow, later, week)) {
                assertEquals(ui.getString(R.string.focus_blocked) + " " + ui.retryLabel(event) + ".",
                    ui.blockMessage(event))
            }
        }
    }

    @Test fun overlayShowsTheNextAvailableTimeOnlyWhenItIsKnown() {
        val later = Block(BlockReason.DAILY, now, now.plusDays(1))
        for (language in listOf("it", "en", "es", "fr")) {
            val ui = context(language)
            assertEquals(ui.getString(R.string.overlay_tomorrow, "10:30"), ui.retryLabel(later))
            assertEquals(null, ui.retryLabel(later.copy(retryAt = now)))
            assertEquals(ui.getString(R.string.overlay_no_retry), ui.retryLabel(later.copy(retryAt = null)))
            val date = requireNotNull(ui.retryLabel(later.copy(retryAt = now.plusDays(2).plusSeconds(3))))
            assertTrue(date, date.contains("31") && date.contains("10:30:03"))
        }
    }
}
