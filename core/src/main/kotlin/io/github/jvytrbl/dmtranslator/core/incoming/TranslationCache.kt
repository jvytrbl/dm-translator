package io.github.jvytrbl.dmtranslator.core.incoming

import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming

/** Second opinion from the other provider, only for messages flagged as ambiguous. */
sealed interface CompareState {
    data object None : CompareState
    data object Pending : CompareState
    class Done(val providerLabel: String, val result: ValidatedIncoming) : CompareState {
        override fun toString(): String = "Done($providerLabel, $result)"
    }
    data object Unavailable : CompareState
}

sealed interface Cached {
    class Done(val result: ValidatedIncoming, val compare: CompareState) : Cached {
        override fun toString(): String = "Done($result, $compare)"
    }
    data class Failed(val reason: FailureReason, val at: Long) : Cached
}

/** Memory-only LRU. Not thread-safe: callers hold their own lock. */
class TranslationCache(private val capacity: Int) {
    init {
        require(capacity > 0)
    }

    private val map = object : LinkedHashMap<String, Cached>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean = size > capacity
    }

    operator fun get(key: String): Cached? = map[key]

    operator fun set(key: String, value: Cached) {
        map[key] = value
    }

    val size: Int get() = map.size

    fun clear() = map.clear()

    override fun toString(): String = "TranslationCache(size=${map.size})"
}
