package io.github.jvytrbl.dmtranslator.core.config

/** Inclusive ratio range: translation length / source length. */
data class RatioRange(val min: Double, val max: Double) {
    init {
        require(min > 0.0 && max >= min) { "invalid ratio range" }
    }

    operator fun contains(value: Double): Boolean = value in min..max
}

/** Translation direction, used to pick length-ratio bounds. */
enum class Direction { AR_TO_EN, ZH_TO_EN, EN_TO_AR, EN_TO_ZH }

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
    val readTimeoutMs: Long = 20_000,
    val callTimeoutMs: Long = 45_000,
    val retryBackoffMs: Long = 1_000,
    /** Default block after a 429 that carries no Retry-After header. */
    val defaultRateLimitBlockMs: Long = 10_000,
    /** Longest Retry-After we will wait for when no fallback provider exists. */
    val maxRetryAfterWaitMs: Long = 15_000,
)

/** Limits for the incoming panel. */
data class FeedConfig(
    /** Entries shown at once; must not exceed [ValidationConfig.maxBatchSize]. */
    val maxEntries: Int = 10,
    /** Translations kept in memory (never on disk), keyed by sanitized text. */
    val cacheSize: Int = 500,
    /** A failed message is retried no sooner than this, so a 429 or outage doesn't cause a request storm. */
    val failedRetryMs: Long = 30_000,
)
