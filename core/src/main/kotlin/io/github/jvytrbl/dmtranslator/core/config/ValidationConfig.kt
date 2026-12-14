package io.github.jvytrbl.dmtranslator.core.config

/** Inclusive ratio range: translation length / source length. */
data class RatioRange(val min: Double, val max: Double) {
    init {
        require(min > 0.0 && max >= min) { "invalid ratio range" }
    }

    operator fun contains(value: Double): Boolean = value in min..max
}

/** Translation direction, used to pick length-ratio bounds. */
enum class Direction { AR_TO_EN, ZH_TO_EN, KO_TO_EN, JA_TO_EN, EN_TO_AR, EN_TO_ZH, EN_TO_KO, EN_TO_JA }

/**
 * Every input limit and output-validation threshold, in one place.
 * Nothing else in the codebase hardcodes these numbers.
 */
data class ValidationConfig(
    // Input size limits
    val maxMessageChars: Int = 1_000,
    val maxBatchSize: Int = 10,
    val maxOutgoingChars: Int = 1_000,

    // Script check: share of letters that must be in the expected script
    val scriptRatioThreshold: Double = 0.60,

    // Length ratio (soft flag)
    val lengthRatio: Map<Direction, RatioRange> = mapOf(
        Direction.AR_TO_EN to RatioRange(0.3, 4.0),
        Direction.ZH_TO_EN to RatioRange(0.8, 8.0),
        Direction.EN_TO_AR to RatioRange(0.3, 4.0),
        Direction.EN_TO_ZH to RatioRange(0.1, 1.5),
        Direction.KO_TO_EN to RatioRange(0.5, 8.0),
        Direction.JA_TO_EN to RatioRange(0.4, 8.0),
        Direction.EN_TO_KO to RatioRange(0.15, 2.0),
        Direction.EN_TO_JA to RatioRange(0.1, 2.0),
    ),
    val shortInputMaxChars: Int = 5,
    val shortInputLengthRatio: RatioRange = RatioRange(0.1, 20.0),

    // "Looks like English" (soft flag)
    val englishCheckMinWords: Int = 4,
    val englishFunctionWordMinShare: Double = 0.10,

    // Per-field output caps
    val maxSlangNotes: Int = 5,
    val maxSlangNoteChars: Int = 200,
    val maxToneChars: Int = 20,
    /** Pronunciation of the original; dropped (not shown) if longer than this or not in Latin letters. */
    val maxRomanizationChars: Int = 1_500,

    // Suggested replies
    val suggestionCount: Int = 3,
    val maxSuggestionChars: Int = 300,
    val maxSuggestionMeaningChars: Int = 300,
    /** Recent friend messages sent as context for suggestions (newest last). */
    val suggestionContextMessages: Int = 3,

    // Arabizi heuristic (only used when enabled in settings)
    val arabiziMinTokenHits: Int = 2,

    // Accessibility tree walk limits
    val scanMaxNodes: Int = 2_500,
    val scanMaxDepth: Int = 80,
)

/** Network behaviour for provider calls. */
data class RequestConfig(
    val minIntervalMs: Long = 2_000,
    val connectTimeoutMs: Long = 10_000,
    /** A translator that sends nothing back for this long is given up on, and the next one is tried. */
    val readTimeoutMs: Long = 10_000,
    val callTimeoutMs: Long = 20_000,
    val retryBackoffMs: Long = 1_000,
    /** Cooldown after a 429 that carries no Retry-After: the provider is skipped for this long. */
    val defaultRateLimitBlockMs: Long = 120_000,
    /** Longest Retry-After we will wait for when no fallback provider exists. */
    val maxRetryAfterWaitMs: Long = 15_000,
    /**
     * After a failure only the user can fix (rejected key, model not available, no credit), that
     * provider is skipped for this long with the same setup, instead of being tried first every time.
     */
    val brokenSkipMs: Long = 120_000,
)

/** When the rate-limit tracker calls a provider "almost limited". */
data class QuotaConfig(
    /** Yellow when less than this share of today's requests or this minute's tokens is left. */
    val warnFraction: Double = 0.2,
)

/** Limits for the incoming panel. */
data class FeedConfig(
    /** Entries shown at once; must not exceed [ValidationConfig.maxBatchSize]. */
    val maxEntries: Int = 10,
    /** Translations kept in memory (never on disk), keyed by sanitized text. */
    val cacheSize: Int = 500,
    /** A failed message is retried no sooner than this, so a 429 or outage doesn't cause a request storm. */
    val failedRetryMs: Long = 30_000,
    /** Earlier lines on screen sent with each request as background (never translated): topic, he/she vs it. */
    val contextMessages: Int = 4,
    /**
     * With several untranslated messages, the newest goes alone first so it shows sooner; the rest
     * follow in one request. Costs one extra request per burst.
     */
    val newestFirst: Boolean = true,
    /** Each background line is cut to this many characters to keep requests small. */
    val contextMaxChars: Int = 300,
    /** A stored translation not seen on screen for this long is dropped, and redone with fresh context if it comes back. */
    val unusedExpiryMs: Long = 60 * 60_000,
)

/** Daily token budget. Totals come from what the providers report (see UsageLedger). */
data class BudgetConfig(
    /** Share of the daily limit at which the panel shows a warning. */
    val warnFraction: Double = 0.80,
    val defaultDailyTokens: Long = 200_000,
    /** Choices offered in Settings; 0 means no limit. */
    val choices: List<Long> = listOf(50_000, 100_000, 200_000, 500_000, 0),
)

/**
 * How the reader tells Instagram screens apart. Instagram's views carry no ids, so it goes by the
 * placeholder text of the screen's typing box. Matched case-insensitively at the start of the hint.
 */
data class ScreenConfig(
    /** A chat's message box (Instagram "Message…", TikTok "Send a message…"). */
    val dmHints: List<String> = listOf("Message", "Send a message"),
    /** Boxes that are not a chat: comments, comment replies, LIVE chat, search (Instagram and TikTok). */
    val otherHints: List<String> = listOf(
        "Add a comment", "Add comment", "Join the conversation", "Reply to", "Say something", "Search", "Ask Meta AI",
    ),
)
