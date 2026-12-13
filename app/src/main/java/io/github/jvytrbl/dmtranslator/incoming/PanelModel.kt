package io.github.jvytrbl.dmtranslator.incoming

import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import kotlinx.coroutines.flow.MutableStateFlow

enum class Notice { NO_DRAFT, REPLACED, COPIED, DRAFT_CHANGED }

sealed interface ReplyState {
    data object Idle : ReplyState
    data class Message(val notice: Notice) : ReplyState

    /** [draft] is the exact text read from the message box; it's compared again before replacing. */
    class Active(val target: TargetLang, val draft: String, val ui: OutgoingUiState) : ReplyState {
        override fun toString(): String = "Active($target, len=${draft.length}, $ui)"
    }
}

/** Panel UI state. Memory only. */
class PanelModel {
    val paused = MutableStateFlow(false)
    val collapsed = MutableStateFlow(false)
    val reply = MutableStateFlow<ReplyState>(ReplyState.Idle)
}

interface PanelActions {
    fun drag(dx: Float, dy: Float)
    fun dragEnd()
    fun resetPosition()
    fun togglePause()
    fun toggleCollapse()
    fun translateReply()
    fun switchReplyTarget()
    fun useReply()
    fun closeReply()
    fun openSettings()
    fun requestDetails(key: String)
}
