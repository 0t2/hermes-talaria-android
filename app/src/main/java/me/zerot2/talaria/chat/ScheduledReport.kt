package me.zerot2.talaria.chat

/**
 * A scheduled task's output that came into a chat as a message: [job] names the task, [body] is
 * what it reported. The message reads as the user's but is not; it is shown as a report.
 */
internal data class ScheduledReport(val job: String, val body: String) {
    companion object {
        /**
         * Stock Hermes, `deliver: bot-chat`: the output becomes a turn in the bot's own chat, and
         * the bot answers it (`cron/scheduler_delivery.py`, `bot_chat_message`).
         */
        private const val BOT_CHAT_PREFIX = "[Cronjob \""
        private const val BOT_CHAT_NAME_END = "\" output — "

        /** Stock Hermes, `attach_to_session` / `cron.mirror_delivery`: a copy put in the target chat. */
        private const val MIRROR_PREFIX = "[Cron delivery: "

        fun parse(text: String): ScheduledReport? {
            val header = text.substringBefore('\n').removeSuffix("\r")
            val job = when {
                text.startsWith(BOT_CHAT_PREFIX) -> header.takeIf { it.endsWith("]") }
                    ?.removePrefix(BOT_CHAT_PREFIX)?.substringBeforeLast(BOT_CHAT_NAME_END, "")
                text.startsWith(MIRROR_PREFIX) -> header.takeIf { it.endsWith("]") }
                    ?.removePrefix(MIRROR_PREFIX)?.removeSuffix("]")
                else -> null
            }
            if (job.isNullOrEmpty()) return null
            return ScheduledReport(job, text.substringAfter('\n', "").replace("\r\n", "\n").trim())
        }
    }
}
