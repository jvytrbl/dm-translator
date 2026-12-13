package io.github.jvytrbl.dmtranslator.core.incoming

/**
 * The only apps the reader works in. Package names must match the accessibility config's
 * android:packageNames. [browse]: comments/captions/Notes via the 文 bubble. [suggest]: reply ideas.
 */
enum class ChatApp(val packages: Set<String>, val browse: Boolean, val suggest: Boolean) {
    INSTAGRAM(setOf("com.instagram.android"), browse = true, suggest = true),

    /** Chats only: auto-translate and the Translate button. Global build and the build used in parts of Asia. */
    TIKTOK(setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"), browse = false, suggest = false),
    ;

    companion object {
        fun from(packageName: CharSequence?): ChatApp? {
            val p = packageName?.toString() ?: return null
            return entries.firstOrNull { p in it.packages }
        }

        val allPackages: Set<String> = entries.flatMapTo(LinkedHashSet()) { it.packages }
    }
}
