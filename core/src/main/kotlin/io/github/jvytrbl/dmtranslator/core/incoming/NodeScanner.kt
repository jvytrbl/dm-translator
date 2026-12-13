package io.github.jvytrbl.dmtranslator.core.incoming

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline

/** Read-only view of an accessibility node, so the walk can be tested without Android. */
interface ScanNode {
    val text: CharSequence?
    val contentDescription: CharSequence?
    val isEditable: Boolean
    val viewId: String?
    /** On screen right now. Lists keep a few items loaded just off screen; those report false. */
    val isVisible: Boolean get() = true
    val childCount: Int
    fun child(index: Int): ScanNode?
}

class ScannedString(val text: String, val viewId: String?, val fromDescription: Boolean = false, val visible: Boolean = true) {
    override fun toString(): String = "ScannedString(len=${text.length}, viewId=$viewId, fromDescription=$fromDescription, visible=$visible)"
}

class ScanResult(
    val strings: List<ScannedString>,
    val nodesVisited: Int,
    val editableSkipped: Int,
    val truncated: Boolean,
) {
    override fun toString(): String = "ScanResult(strings=${strings.size}, nodes=$nodesVisited, editableSkipped=$editableSkipped, truncated=$truncated)"

    /**
     * Screen text for translation. An accessibility label that merely wraps text already visible on
     * screen (e.g. "Name: message") is dropped so the same message isn't listed twice.
     * [visibleOnly]: leave out items loaded just off screen. If nothing reports being on screen (an app
     * that doesn't fill in visibility), everything is kept rather than showing nothing.
     */
    fun messageTexts(visibleOnly: Boolean = false): List<String> {
        val strings = if (visibleOnly && this.strings.any { it.visible }) this.strings.filter { it.visible } else this.strings
        val visible = strings.asSequence()
            .filter { !it.fromDescription }
            .map { it.text.trim() }
            .filter { t -> t.length >= 2 && t.any { it.isLetter() } }
            .toSet()
        return strings
            .filter { s -> !s.fromDescription || visible.none { v -> v != s.text && s.text.contains(v) } }
            .map { it.text }
    }
}

/** Depth-first, document-order walk. Editable nodes (the composer) and their subtrees are skipped. */
class NodeScanner(private val config: ValidationConfig) {

    fun scan(root: ScanNode): ScanResult {
        val out = ArrayList<ScannedString>()
        var visited = 0
        var editable = 0
        var truncated = false
        val stack = ArrayDeque<Pair<ScanNode, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            if (visited >= config.scanMaxNodes) {
                truncated = true
                break
            }
            val (node, depth) = stack.removeLast()
            visited++
            if (node.isEditable) {
                editable++
                continue
            }
            val text = node.text?.toString()?.takeIf { it.isNotBlank() }
            val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            val shown = node.isVisible
            text?.let { out += ScannedString(it, node.viewId, visible = shown) }
            if (desc != null && desc != text) out += ScannedString(desc, node.viewId, fromDescription = true, visible = shown)

            if (node.childCount > 0) {
                if (depth + 1 > config.scanMaxDepth) {
                    truncated = true
                    continue
                }
                for (i in node.childCount - 1 downTo 0) {
                    node.child(i)?.let { stack.addLast(it to depth + 1) }
                }
            }
        }
        return ScanResult(out, visited, editable, truncated)
    }
}

/** Counts only. Used by the readability probe; never holds message text. */
data class ProbeSummary(
    val nodesVisited: Int,
    val textStrings: Int,
    /** Strings containing any Arabic-block or CJK code point, before sanitizing and the gate. */
    val rawWithScript: Int,
    val arabic: Int,
    val chinese: Int,
    val editableSkipped: Int,
    val truncated: Boolean,
    val topViewIds: List<Pair<String, Int>>,
) {
    companion object {
        private fun isArabicOrCjkCodePoint(cp: Int): Boolean =
            cp in 0x0600..0x06FF || cp in 0x0750..0x077F || cp in 0xFB50..0xFDFF || cp in 0xFE70..0xFEFF ||
                cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF

        fun from(result: ScanResult, pipeline: InputPipeline, arabiziEnabled: Boolean): ProbeSummary {
            var ar = 0
            var zh = 0
            var raw = 0
            val ids = HashMap<String, Int>()
            for (s in result.strings) {
                if (s.text.codePoints().anyMatch(::isArabicOrCjkCodePoint)) raw++
                val c = pipeline.prepareIncoming(listOf(s.text), arabiziEnabled).firstOrNull() ?: continue
                if (c.source == SourceLang.AR) ar++ else zh++
                val id = s.viewId ?: "(no view id)"
                ids[id] = (ids[id] ?: 0) + 1
            }
            return ProbeSummary(
                nodesVisited = result.nodesVisited,
                textStrings = result.strings.size,
                rawWithScript = raw,
                arabic = ar,
                chinese = zh,
                editableSkipped = result.editableSkipped,
                truncated = result.truncated,
                topViewIds = ids.entries.sortedByDescending { it.value }.take(5).map { it.key to it.value },
            )
        }
    }
}
