package io.github.jvytrbl.dmtranslator.core.incoming

import io.github.jvytrbl.dmtranslator.core.config.ScreenConfig

/** DM: a chat, where translation is automatic and reply help is on. BROWSE: anywhere else in Instagram. */
enum class ScreenMode { DM, BROWSE }

/** What a typing box's placeholder says about the screen. */
enum class BoxKind { DM, OTHER, UNKNOWN }

class ScreenRules(private val config: ScreenConfig = ScreenConfig()) {

    fun boxKind(hint: String?): BoxKind {
        val h = hint?.trim().orEmpty()
        if (h.isEmpty()) return BoxKind.UNKNOWN
        return when {
            config.dmHints.any { h.startsWith(it, ignoreCase = true) } -> BoxKind.DM
            config.otherHints.any { h.startsWith(it, ignoreCase = true) } -> BoxKind.OTHER
            else -> BoxKind.UNKNOWN
        }
    }

    /**
     * [hasBox]: the screen has one typing box. [hint]: its placeholder, if shown. [rememberedKind]: what
     * this same box was when its placeholder was last visible (the placeholder disappears once typed into).
     * A box that can't be identified keeps the earlier behaviour (DM), so reply help never goes missing.
     */
    fun mode(hasBox: Boolean, hint: String?, rememberedKind: BoxKind?): ScreenMode {
        if (!hasBox) return ScreenMode.BROWSE
        val kind = boxKind(hint).takeIf { it != BoxKind.UNKNOWN } ?: rememberedKind ?: BoxKind.UNKNOWN
        return if (kind == BoxKind.OTHER) ScreenMode.BROWSE else ScreenMode.DM
    }

    /**
     * Browse screens: drops the DM inbox's last-message previews ("text · 2h"), which are cut off and
     * appear in full inside the chat.
     */
    fun browseTexts(texts: List<String>): List<String> = texts.filterNot { PREVIEW.containsMatchIn(it) }

    private companion object {
        val PREVIEW = Regex("""\s·\s*(\d+\s?(s|m|h|d|w|min|mins|hr|hrs|wk|wks)|now)\s*$""", RegexOption.IGNORE_CASE)
    }
}
