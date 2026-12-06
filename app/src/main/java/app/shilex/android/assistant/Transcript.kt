package app.shilex.android.assistant

import java.io.File

data class Line(val id: Long, val fromUser: Boolean, val text: String, val imagePath: String? = null)

/** Builds conversation lines from streamed transcription pieces and images. */
class Transcript(private val limit: Int = 60) {
    private val lines = ArrayList<Line>()
    private var nextId = 0L
    private var open = false

    @Synchronized
    fun add(fromUser: Boolean, piece: String): List<Line> {
        val last = lines.lastOrNull()
        if (open && last != null && last.fromUser == fromUser && last.imagePath == null) {
            val merged = (last.text + piece).replace(SPACES, " ").trim()
            lines[lines.lastIndex] = last.copy(text = merged, imagePath = findImagePath(merged))
        } else {
            val clean = piece.trim()
            lines += Line(nextId++, fromUser, clean, if (!fromUser) findImagePath(clean) else null)
            if (lines.size > limit) lines.removeAt(0)
            open = true
        }
        return lines.toList()
    }

    @Synchronized
    fun addImage(fromUser: Boolean, imagePath: String, text: String = ""): List<Line> {
        lines += Line(nextId++, fromUser, text.trim(), imagePath)
        if (lines.size > limit) lines.removeAt(0)
        open = false
        return lines.toList()
    }

    /** The next piece starts a new line, even from the same side. */
    @Synchronized
    fun endTurn() {
        open = false
    }

    @Synchronized
    fun snapshot(): List<Line> = lines.toList()

    private fun findImagePath(text: String): String? {
        val match = IMG_PATH.find(text)?.value ?: return null
        return match.takeIf { File(it).exists() }
    }

    private companion object {
        val SPACES = Regex("""\s+""")
        val IMG_PATH = Regex("""/(?:sdcard|storage/emulated/0|data)/[^\s"'<>]+\.(?:png|jpe?g|webp)""", RegexOption.IGNORE_CASE)
    }
}
