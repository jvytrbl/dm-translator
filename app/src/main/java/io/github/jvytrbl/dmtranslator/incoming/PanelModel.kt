package io.github.jvytrbl.dmtranslator.incoming

import io.github.jvytrbl.dmtranslator.core.incoming.ChatApp
import io.github.jvytrbl.dmtranslator.core.incoming.ScreenMode
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedSuggestion
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingError
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import kotlinx.coroutines.flow.MutableStateFlow

enum class Notice { NO_DRAFT, REPLACED, COPIED, DRAFT_CHANGED, INSERTED, BOX_NOT_EMPTY }

sealed interface ReplyState {
    data object Idle : ReplyState
    data class Message(val notice: Notice) : ReplyState

    /** [draft] is the exact text read from the message box; it's compared again before replacing. */
    class Active(val target: TargetLang, val draft: String, val ui: OutgoingUiState) : ReplyState {
        override fun toString(): String = "Active($target, len=${draft.length}, $ui)"
    }

    /** Reply ideas for the message with [forKey] (the one on the card when Suggest was tapped). */
    class Suggest(val target: TargetLang, val forKey: String?, val ui: SuggestUi) : ReplyState {
        override fun toString(): String = "Suggest($target, $ui)"
    }
}

sealed interface SuggestUi {
    data object Working : SuggestUi
    class Ready(val replies: List<ValidatedSuggestion>) : SuggestUi {
        override fun toString(): String = "Ready(${replies.size})"
    }
    data class Error(val error: OutgoingError) : SuggestUi
    data object NoContext : SuggestUi
}

/** Browse screens: foreign lines on screen now, and how many of them aren't translated on the card yet. Counts only. */
data class BrowseInfo(val onScreen: Int = 0, val new: Int = 0)

/** Panel UI state. Memory only. */
class PanelModel {
    val paused = MutableStateFlow(false)
    /** DM chats only: the user shrank the card to the bubble. */
    val collapsed = MutableStateFlow(false)
    val app = MutableStateFlow(ChatApp.INSTAGRAM)
    val mode = MutableStateFlow(ScreenMode.DM)
    /** Browse screens only: the user tapped the bubble; resets on every screen-type change. */
    val browseOpen = MutableStateFlow(false)
    val browse = MutableStateFlow(BrowseInfo())
    val reply = MutableStateFlow<ReplyState>(ReplyState.Idle)
}

interface PanelActions {
    fun drag(dx: Float, dy: Float)
    fun dragEnd()
    fun resetPosition()
    fun togglePause()
    fun toggleCollapse()
    fun translateReply()
    fun switchReplyTarget(target: TargetLang)
    fun suggestReplies(key: String?)
    fun switchSuggestTarget(target: TargetLang)
    fun useSuggestion(index: Int)
    fun keepGoingToday()
    fun useReply()
    fun closeReply()
    fun openSettings()
    fun requestDetails(key: String)
    fun translateNew()
    fun clearMemory()

    /** "Try again" on one failed message ([key]), or every failed message (null). */
    fun retry(key: String?)

    /** Refresh icon: read the screen again now and retry what failed. */
    fun refresh()
}

/**
 * Retry timing for failed messages. [autoAt]: when they are retried by themselves.
 * [restingUntil]: set when every ready translator is cooling down after "too many requests";
 * nothing is sent until then, and Try again waits too.
 */
data class RetryInfo(val autoAt: Long? = null, val restingUntil: Long? = null)
