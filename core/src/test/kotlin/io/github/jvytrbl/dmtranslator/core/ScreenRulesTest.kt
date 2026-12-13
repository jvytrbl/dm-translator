package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.incoming.BoxKind
import io.github.jvytrbl.dmtranslator.core.incoming.ScreenMode
import io.github.jvytrbl.dmtranslator.core.incoming.ScreenRules
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenRulesTest {
    private val rules = ScreenRules()

    @Test
    fun `message box placeholder means a DM chat`() {
        assertEquals(BoxKind.DM, rules.boxKind("Message…"))
        assertEquals(BoxKind.DM, rules.boxKind("  message..."))
        assertEquals(ScreenMode.DM, rules.mode(hasBox = true, hint = "Message…", rememberedKind = null))
    }

    @Test
    fun `comment and search boxes mean browse`() {
        listOf("Add a comment for shoraint_3…", "Join the conversation…", "Reply to shoraint_3…", "Search", "Ask Meta AI or Search").forEach {
            assertEquals(it, BoxKind.OTHER, rules.boxKind(it))
            assertEquals(it, ScreenMode.BROWSE, rules.mode(hasBox = true, hint = it, rememberedKind = null))
        }
    }

    @Test
    fun `no typing box means browse`() {
        assertEquals(ScreenMode.BROWSE, rules.mode(hasBox = false, hint = null, rememberedKind = BoxKind.DM))
    }

    @Test
    fun `a typed-in box keeps what it was when its placeholder showed`() {
        assertEquals(ScreenMode.BROWSE, rules.mode(hasBox = true, hint = null, rememberedKind = BoxKind.OTHER))
        assertEquals(ScreenMode.DM, rules.mode(hasBox = true, hint = null, rememberedKind = BoxKind.DM))
    }

    @Test
    fun `an unidentified box keeps the old DM behaviour`() {
        assertEquals(BoxKind.UNKNOWN, rules.boxKind("Send message"))
        assertEquals(ScreenMode.DM, rules.mode(hasBox = true, hint = "Send message", rememberedKind = null))
        assertEquals(ScreenMode.DM, rules.mode(hasBox = true, hint = null, rememberedKind = null))
    }

    @Test
    fun `inbox previews are dropped and other text is kept`() {
        val kept = rules.browseTexts(listOf("你好吗 · 2h", "مرحبا · now", "سلام · 3 d", "今天去哪里玩", "1h ago 好", "价格 · 100"))
        assertEquals(listOf("今天去哪里玩", "1h ago 好", "价格 · 100"), kept)
    }

    @Test fun `TikTok chat box is a chat and its comment and LIVE boxes are not`() {
        assertEquals(BoxKind.DM, rules.boxKind("Send a message..."))
        assertEquals(BoxKind.OTHER, rules.boxKind("Add comment..."))
        assertEquals(BoxKind.OTHER, rules.boxKind("Say something nice"))
    }
}
