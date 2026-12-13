package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.incoming.NodeScanner
import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import io.github.jvytrbl.dmtranslator.core.incoming.ScanNode
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeScannerTest {
    private class N(
        override val text: CharSequence? = null,
        override val contentDescription: CharSequence? = null,
        override val isEditable: Boolean = false,
        override val viewId: String? = null,
        override val isVisible: Boolean = true,
        val kids: List<N?> = emptyList(),
    ) : ScanNode {
        override val childCount: Int get() = kids.size
        override fun child(index: Int): ScanNode? = kids[index]
    }

    private val config = ValidationConfig()
    private val scanner = NodeScanner(config)

    @Test fun `collects text and content descriptions in document order`() {
        val root = N(kids = listOf(N(text = "a", kids = listOf(N(contentDescription = "b"))), N(text = "c")))
        assertEquals(listOf("a", "b", "c"), scanner.scan(root).strings.map { it.text })
    }

    @Test fun `editable nodes and their subtrees are skipped`() {
        val composer = N(text = Fixtures.KHAYES, isEditable = true, kids = listOf(N(text = "inside")))
        val r = scanner.scan(N(kids = listOf(N(text = "msg"), composer)))
        assertEquals(listOf("msg"), r.strings.map { it.text })
        assertEquals(1, r.editableSkipped)
    }

    @Test fun `identical text and description on one node is collected once`() {
        assertEquals(1, scanner.scan(N(text = "x", contentDescription = "x")).strings.size)
    }

    @Test fun `null and blank values and null children are ignored`() {
        val r = scanner.scan(N(text = "  ", contentDescription = null, kids = listOf(null, N(text = ""))))
        assertTrue(r.strings.isEmpty())
    }

    @Test fun `node limit stops the walk and marks the result truncated`() {
        val root = N(kids = (1..10).map { N(text = "t$it") })
        val r = NodeScanner(config.copy(scanMaxNodes = 4)).scan(root)
        assertEquals(4, r.nodesVisited)
        assertTrue(r.truncated)
    }

    @Test fun `depth limit stops descent and marks the result truncated`() {
        var deep = N(text = "leaf")
        repeat(10) { deep = N(kids = listOf(deep)) }
        val r = NodeScanner(config.copy(scanMaxDepth = 5)).scan(deep)
        assertTrue(r.strings.isEmpty())
        assertTrue(r.truncated)
    }

    @Test fun `view id is kept with each string and toString never shows text`() {
        val r = scanner.scan(N(text = Fixtures.KHAYES, viewId = "pkg:id/message"))
        assertEquals("pkg:id/message", r.strings.single().viewId)
        assertFalse(r.toString().contains("خايس"))
        assertFalse(r.strings.single().toString().contains("خايس"))
    }

    @Test fun `probe summary counts readable Arabic and Chinese strings without keeping text`() {
        val root = N(
            kids = listOf(
                N(text = Fixtures.KHAYES, viewId = "ig:id/msg"),
                N(text = Fixtures.CHINESE, viewId = "ig:id/msg"),
                N(text = Fixtures.MIXED_AR_EN, viewId = "ig:id/msg"),
                N(text = "Seen", viewId = "ig:id/status"),
                N(text = "type here", isEditable = true),
            ),
        )
        val s = ProbeSummary.from(scanner.scan(root), InputPipeline(config), arabiziEnabled = false)
        assertEquals(4, s.textStrings)
        assertEquals(2, s.arabic)
        assertEquals(1, s.chinese)
        assertEquals(1, s.editableSkipped)
        assertEquals(listOf("ig:id/msg" to 3), s.topViewIds)
        assertEquals(3, s.rawWithScript)
        assertFalse(s.toString().contains("خايس"))
    }

    @Test fun `raw count sees script characters that the gate later rejects`() {
        // Arabic letter mark (format char) only: raw sees an Arabic-block char, the gate rejects it.
        val root = N(kids = listOf(N(text = "hello\u061C"), N(text = Fixtures.KHAYES)))
        val s = ProbeSummary.from(scanner.scan(root), InputPipeline(config), arabiziEnabled = false)
        assertEquals(2, s.rawWithScript)
        assertEquals(1, s.arabic)
    }

    @Test fun `a label that wraps visible text is not listed twice`() {
        val root = N(kids = listOf(N(text = "خايس هنا", contentDescription = "Shoraint: خايس هنا"), N(text = "Gogogo")))
        assertEquals(listOf("خايس هنا", "Gogogo"), scanner.scan(root).messageTexts())
    }

    @Test fun `a label with no matching visible text is kept`() {
        val root = N(kids = listOf(N(contentDescription = "صورة من صديقك"), N(text = "Gogogo")))
        assertEquals(listOf("صورة من صديقك", "Gogogo"), scanner.scan(root).messageTexts())
    }

    @Test fun `tiny visible strings do not knock out labels`() {
        val root = N(kids = listOf(N(text = "·"), N(text = "a"), N(contentDescription = "رسالة صوتية · a")))
        assertEquals(listOf("·", "a", "رسالة صوتية · a"), scanner.scan(root).messageTexts())
    }

    @Test fun `messages loaded just off screen are left out when only visible text is asked for`() {
        val root = N(kids = listOf(N(text = "old, scrolled away", isVisible = false), N(text = "on screen")))
        val r = scanner.scan(root)
        assertEquals(listOf("on screen"), r.messageTexts(visibleOnly = true))
        assertEquals(listOf("old, scrolled away", "on screen"), r.messageTexts())
    }

    @Test fun `if nothing reports being on screen, everything is kept`() {
        val root = N(isVisible = false, kids = listOf(N(text = "a", isVisible = false), N(text = "b", isVisible = false)))
        assertEquals(listOf("a", "b"), scanner.scan(root).messageTexts(visibleOnly = true))
    }
}
