package proveit

import kotlinx.serialization.Serializable

@Serializable
data class Tag(val id: String, val name: String, val createdAt: Long) {
    companion object {
        /** Trims, joins lines and limits the length. null if nothing is left. */
        fun clean(name: String): String? {
            val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            // Whole characters, so that an emoji is not cut in half.
            val end = if (words.codePointCount(0, words.length) > 40) words.offsetByCodePoints(0, 40) else words.length
            return words.substring(0, end).ifEmpty { null }
        }
    }
}
