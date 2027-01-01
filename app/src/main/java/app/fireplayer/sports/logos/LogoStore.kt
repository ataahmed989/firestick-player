package app.fireplayer.sports.logos

import app.fireplayer.sports.League
import app.fireplayer.ui.Refused
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The team and league logos the viewer sent to this TV, the same for every profile: the pictures in `marks`, each
 * there once and named by what's in it ([LogoIntake.nameOf]), and an `index` that says whose is which. The index is
 * all that counts. A new one takes the old one's place in one step, after its pictures are there, so a change that
 * breaks off anywhere leaves what was there before; and a picture that's replaced has another name, so nothing kept
 * from the old one is ever shown for it. Any thread, never the main one.
 */
class LogoStore(private val dir: File) {

    /**
     * Whose logo is which picture: a pack's ([pack], by [LogoKey.inPack]), and before those the ones the viewer chose
     * one at a time ([own], by [LogoKey.own]), which a pack never takes away.
     */
    class Index(val pack: Map<String, String> = emptyMap(), val own: Map<String, String> = emptyMap()) {

        val size: Int get() = pack.size + own.size

        /**
         * The picture for [whose]. A pack may name a soccer team in only one of the competitions it plays in: its id
         * is the same in all of them.
         */
        fun mark(whose: LogoKey): String? = own[whose.own] ?: pack[whose.inPack] ?: everywhere(whose).firstNotNullOfOrNull { pack[it] }

        val marks: Set<String> get() = HashSet<String>(pack.values).apply { addAll(own.values) }

        /** Without [whose]'s logo: the viewer's own choice, so that the pack's shows again; where there's none, the pack's. */
        fun without(whose: LogoKey): Index =
            if (whose.own in own) Index(pack, own - whose.own) else Index(pack - everywhere(whose).toSet(), own)

        /** The names a pack can have [whose]'s logo under. */
        private fun everywhere(whose: LogoKey): List<String> =
            if (whose.self || !whose.league.soccer) listOf(whose.inPack) else SOCCER.map { whose.copy(league = it).inPack }

        private companion object {
            val SOCCER = League.entries.filter { it.soccer }
        }
    }

    private val marks = File(dir, "marks")
    private val incoming = File(dir, "incoming")
    private val file = File(dir, "index")

    /** Room left on the TV's storage, bytes. */
    val room: Long get() = generateSequence(dir) { it.parentFile }.first { it.exists() }.usableSpace

    fun picture(mark: String) = File(marks, mark)

    @Synchronized
    fun read(): Index {
        val pack = HashMap<String, String>()
        val own = HashMap<String, String>()
        try {
            file.bufferedReader().use { r ->
                if (r.readLine() != HEAD) return Index()
                for (line in r.lineSequence()) {
                    val (kind, whose, mark) = line.split(' ').takeIf { it.size == 3 && MARK.matches(it[2]) } ?: continue
                    // The same few pictures' names over and over: one copy of each.
                    (if (kind == OWN) own else pack)[whose] = mark
                }
            }
        } catch (e: IOException) {
            return Index()
        }
        return Index(pack, own)
    }

    /** An empty folder for what a phone sends; what an earlier time left behind goes first. */
    @Synchronized
    fun staging(): File {
        tidy(read())
        val made = File(incoming, "pictures")
        if (!made.mkdirs()) throw Refused(NO_ROOM)
        return made
    }

    /** What the phone sent, before it's looked into. */
    val sent: File get() = File(incoming, "sent")

    /** Lets go of what the phone sent and all that was made of it. */
    @Synchronized
    fun drop() {
        incoming.deleteRecursively()
    }

    /** Keeps [index] in place of the one there is, with the new pictures in [staged]; if it can't, all stays as it was. */
    @Synchronized
    fun commit(index: Index, staged: File? = null) {
        val before = read().marks
        val moved = ArrayList<File>()
        try {
            marks.mkdirs()
            for (from in staged?.listFiles().orEmpty()) {
                val to = picture(from.name)
                if (!from.renameTo(to)) throw IOException("Not kept")
                moved += to
            }
            write(index)
        } catch (e: IOException) {
            for (f in moved) if (f.name !in before) f.delete()
            throw Refused("The logos couldn't be saved. Nothing was changed.")
        }
        tidy(index)
    }

    private fun write(index: Index) {
        val next = File(dir, "index.new")
        try {
            FileOutputStream(next).use { out ->
                val w = out.bufferedWriter()
                w.write("$HEAD\n")
                for ((whose, mark) in index.pack) w.write("$PACK $whose $mark\n")
                for ((whose, mark) in index.own) w.write("$OWN $whose $mark\n")
                w.flush()
                out.fd.sync()
            }
            if (!next.renameTo(file)) throw IOException("Not kept")
        } catch (e: IOException) {
            next.delete()
            throw e
        }
    }

    /** [data], a sound picture ([LogoIntake.one]), is [whose] logo from here on, whatever a pack says. */
    @Synchronized
    fun keep(whose: LogoKey, data: ByteArray): Index {
        val now = read()
        val name = LogoIntake.nameOf(data)
        val next = Index(now.pack, now.own + (whose.own to name))
        val staged = staging()
        if (!picture(name).exists()) put(File(staged, name), data)
        commit(next, staged)
        return next
    }

    /** Writes [data] to [file], which is on the storage before any index names it. */
    fun put(file: File, data: ByteArray) {
        if (room < data.size + RESERVE) throw Refused(NO_ROOM)
        try {
            FileOutputStream(file).use {
                it.write(data)
                it.fd.sync()
            }
        } catch (e: IOException) {
            throw Refused(NO_ROOM)
        }
    }

    /** What nothing in [index] shows, and what a time that broke off left, goes. */
    private fun tidy(index: Index) {
        incoming.deleteRecursively()
        val used = index.marks
        for (name in marks.list().orEmpty()) if (name !in used) picture(name).delete()
    }

    companion object {
        const val NO_ROOM = "There isn't enough free space on this TV."
        /** Room that's left alone, for the TV and its other apps, bytes. */
        const val RESERVE = 100L shl 20

        private const val HEAD = "logos 1"
        private const val PACK = "pack"
        private const val OWN = "own"
        private val MARK = Regex("[0-9a-f]{32}")
    }
}
