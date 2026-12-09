package app.fireplayer.subs

/**
 * What a picture subtitle read as text shows ([PictureText]): the words of each picture once they're read, top to
 * bottom; nothing for one not read yet or with no words in it. The picture itself never shows.
 */
internal object PictureLines {
    /** Which pictures' words show, top to bottom. [texts]: each picture's words (null: not read yet); [lines]: where each sits (null: not given). */
    fun shown(texts: List<String?>, lines: List<Float?>): List<Int> =
        texts.indices.filter { !texts[it].isNullOrEmpty() }.sortedBy { lines[it] ?: 0f }

    /** Whether some picture's words aren't read yet. */
    fun waiting(texts: List<String?>): Boolean = texts.any { it == null }
}
