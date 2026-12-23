package ru.mailmind.app.model

object AutoSortPolicy {
    const val IMPORTANT_THRESHOLD = 70
    const val MIN_CONFIDENCE = 0.75

    fun isEligible(
        category: MailCategory,
        importance: Int,
        needsReply: Boolean,
        confidence: Double,
    ): Boolean {
        if (category == MailCategory.SPAM) return false
        if (importance >= IMPORTANT_THRESHOLD) return false
        if (needsReply) return false
        if (confidence < MIN_CONFIDENCE) return false
        return true
    }
}
