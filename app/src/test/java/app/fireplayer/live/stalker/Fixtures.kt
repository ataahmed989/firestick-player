package app.fireplayer.live.stalker

object Fixtures {
    fun text(name: String): String =
        requireNotNull(Fixtures::class.java.classLoader!!.getResourceAsStream("stalker/$name")) { "no fixture $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }
}
