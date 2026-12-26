package it.timeapp

import android.content.Context
import android.text.format.DateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class BlockReason { GROUP, DAILY, OPENS, SESSION, PAUSE, SCHEDULE, FOCUS }

data class Block(
    val reason: BlockReason,
    val now: ZonedDateTime,
    val retryAt: ZonedDateTime?,
    val groupName: String? = null
)

internal fun Context.blockReason(block: Block, rule: Rule?): String =
    when (block.reason) {
        BlockReason.GROUP -> getString(R.string.block_group, block.groupName)
        BlockReason.DAILY -> if (rule != null && rule.daily > 0) {
            resources.getQuantityString(R.plurals.block_daily_minutes, rule.daily, rule.daily)
        } else getString(R.string.block_daily)
        BlockReason.OPENS -> if (block.groupName != null) getString(R.string.group_block_opens, block.groupName)
            else getString(R.string.block_opens)
        BlockReason.SESSION -> if (block.groupName != null) {
            getString(R.string.group_block_session, block.groupName)
        } else if (rule != null && rule.session > 0) {
            resources.getQuantityString(R.plurals.block_session_minutes, rule.session, rule.session)
        } else getString(R.string.block_session)
        BlockReason.PAUSE -> if (block.groupName != null) getString(R.string.group_block_pause, block.groupName)
            else getString(R.string.block_pause)
        BlockReason.SCHEDULE -> if (block.groupName != null) getString(R.string.group_block_schedule, block.groupName)
            else getString(R.string.block_schedule)
        BlockReason.FOCUS -> getString(R.string.focus_blocked)
    }

fun Context.blockMessage(block: Block, rule: Rule? = null): String {
    val reason = blockReason(block, rule)
    return retryLabel(block, reason) ?: reason
}

private fun Context.retryDate(at: ZonedDateTime): String {
    val locale = appLocale
    val pattern = DateFormat.getBestDateTimePattern(locale, "EEEdMMM")
    return at.format(DateTimeFormatter.ofPattern(pattern, locale))
}

// Focus can end while an individual or group limit still applies.
private fun Context.focusEndLabel(block: Block): String? {
    val end = block.retryAt ?: return getString(R.string.focus_all_week)
    if (!end.isAfter(block.now)) return null
    val time = clockLabel(end, seconds = end.second != 0)
    val today = block.now.toLocalDate()
    return when (end.toLocalDate()) {
        today -> getString(R.string.focus_until, time)
        today.plusDays(1) -> getString(R.string.focus_until_tomorrow, time)
        else -> getString(R.string.focus_until_date, retryDate(end), time)
    }
}

// The overlay gives the next available time its own line. Previews use a full sentence.
internal fun Context.retryLabel(block: Block, reason: String? = null): String? {
    if (block.reason == BlockReason.FOCUS) {
        val label = focusEndLabel(block) ?: return null
        return if (reason == null) label else "$reason $label."
    }
    val retryAt = block.retryAt ?: return if (reason == null) getString(R.string.overlay_no_retry)
        else getString(R.string.block_no_retry, reason)
    if (!retryAt.isAfter(block.now)) return null
    val time = clockLabel(retryAt, seconds = retryAt.second != 0)
    val today = block.now.toLocalDate()
    return when (retryAt.toLocalDate()) {
        today -> if (reason == null) getString(R.string.overlay_today, time)
            else getString(R.string.block_retry_today, reason, time)
        today.plusDays(1) -> if (reason == null) getString(R.string.overlay_tomorrow, time)
            else getString(R.string.block_retry_tomorrow, reason, time)
        else -> {
            val date = retryDate(retryAt)
            if (reason == null) getString(R.string.overlay_date, date, time)
            else getString(R.string.block_retry_date, reason, date, time)
        }
    }
}
