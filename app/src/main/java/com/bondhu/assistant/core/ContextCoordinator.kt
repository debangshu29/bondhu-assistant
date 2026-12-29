package com.bondhu.assistant.core

/**
 * Smart Context Coordinator.
 * Decides what happens when a user taps the cute Bondhu character again
 * while an earlier task/thought is still running:
 *  - CANCEL: halt everything immediately
 *  - PARALLEL_QUICK: run quick unrelated offline action without dropping active context
 *  - MERGE_CONTEXT: combine both utterances into one richer prompt before acting
 */
enum class FollowUpDecision {
    CANCEL,
    PARALLEL_QUICK,
    MERGE_CONTEXT
}

object ContextCoordinator {

    private val CANCEL_CUES = listOf(
        "stop", "cancel", "never mind", "leave it", "forget it",
        "থামো", "থাম", "বাদ দাও", "না থাক", "বন্ধ করো"
    )

    private val CONTINUATION_CUES = listOf(
        "also", "and ", "wait", "actually", "instead", "make it", "no i meant", "plus",
        "আর", "এবং", "আচ্ছা", "দাঁড়াও", "না ওটা", "বদলে", "বরং", "ওইটা", "এটা"
    )

    fun decide(activeTask: String, newUtterance: String, isQuickOfflineCommand: Boolean): FollowUpDecision {
        val low = newUtterance.trim().lowercase()
        if (CANCEL_CUES.any { low == it || low.startsWith("$it ") }) {
            return FollowUpDecision.CANCEL
        }
        if (activeTask.isBlank()) {
            return if (isQuickOfflineCommand) FollowUpDecision.PARALLEL_QUICK else FollowUpDecision.MERGE_CONTEXT
        }
        if (CONTINUATION_CUES.any { low.startsWith(it) || low.contains(" $it") }) {
            return FollowUpDecision.MERGE_CONTEXT
        }
        if (isQuickOfflineCommand) {
            return FollowUpDecision.PARALLEL_QUICK
        }
        return FollowUpDecision.MERGE_CONTEXT
    }

    /** Detects whether a user paused mid-sentence so Patient mode adds extra grace time. */
    fun looksUnfinished(partialText: String): Boolean {
        val trimmed = partialText.trim().lowercase()
        if (trimmed.isEmpty()) return false
        val trailingCues = listOf(
            "and", "or", "but", "to", "for", "with", "that", "um", "uh", "wait", "call", "send", "remind",
            "আর", "এবং", "বা", "যে", "কিন্তু", "আমি", "একটু", "দাঁড়াও", "বলছিলাম", "ওই"
        )
        return trailingCues.any { trimmed.endsWith(it) } || trimmed.endsWith("…") || trimmed.endsWith("...")
    }
}
