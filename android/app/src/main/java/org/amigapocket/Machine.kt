package org.amigapocket

enum class Shape { WEDGE, DESK, CDTV, CD32 }

/** What each emulated computer looks like, and which of the core's model presets belong to it. */
class Machine(
    val name: String, val badge: String, val spec: String, val models: List<String>, val first: String,
    val case: Int, val key: Int, val mod: Int, val ink: Int, val shape: Shape, val keypad: Boolean = true,
) {
    companion object {
        private const val INK = 0xFF35322F.toInt()
        private const val KEY = 0xFFF1EDE2.toInt()
        private const val MOD = 0xFFB9B4A8.toInt()
        val ALL = listOf(
            Machine("Automatic", "AMIGA", "Picks the Amiga that suits the disk, hard drive or CD", listOf("auto"), "auto",
                0xFFDCD6C6.toInt(), KEY, MOD, INK, Shape.WEDGE),
            Machine("A500", "AMIGA 500", "68000 at 7 MHz, OCS, 1987", listOf("A500OG", "A500", "A500ECS"), "A500",
                0xFFDCD6C6.toInt(), KEY, MOD, INK, Shape.WEDGE),
            Machine("A500+", "AMIGA 500+", "68000 at 7 MHz, ECS, 1991", listOf("A500PLUS"), "A500PLUS",
                0xFFDFDACC.toInt(), 0xFFF3F0E6.toInt(), 0xFFBDB9AE.toInt(), INK, Shape.WEDGE),
            Machine("A600", "AMIGA 600", "68000 at 7 MHz, ECS, 1992", listOf("A600OG", "A600"), "A600",
                0xFFE1DDD1.toInt(), 0xFFF4F1E8.toInt(), 0xFFC2BEB3.toInt(), INK, Shape.WEDGE, false),
            Machine("A1200", "AMIGA 1200", "68020 at 14 MHz, AGA, 1992", listOf("A1200OG", "A1200"), "A1200",
                0xFFE3DFD4.toInt(), 0xFFF5F2EA.toInt(), 0xFFC5C1B7.toInt(), INK, Shape.WEDGE),
            Machine("A2000", "AMIGA 2000", "68000 at 7 MHz, 1987", listOf("A2000OG", "A2000"), "A2000OG",
                0xFFD6D0C0.toInt(), 0xFFEEE9DC.toInt(), 0xFFB4AFA2.toInt(), INK, Shape.DESK),
            Machine("A4000", "AMIGA 4000", "68030 or 68040 at 25 MHz, AGA, 1992", listOf("A4030", "A4040"), "A4030",
                0xFFDEDACD.toInt(), 0xFFF2EFE6.toInt(), 0xFFBFBBB0.toInt(), INK, Shape.DESK),
            Machine("CDTV", "COMMODORE CDTV", "68000 at 7 MHz, CD-ROM, 1991", listOf("CDTV"), "CDTV",
                0xFF38393C.toInt(), 0xFF55575B.toInt(), 0xFF45474A.toInt(), 0xFFEDEBE5.toInt(), Shape.CDTV),
            Machine("CD32", "AMIGA CD32", "68020 at 14 MHz, AGA, CD-ROM, 1993", listOf("CD32", "CD32FR"), "CD32",
                0xFF6A6C71.toInt(), 0xFF84868B.toInt(), 0xFF56585D.toInt(), 0xFFF2F0EA.toInt(), Shape.CD32),
        )
        /** Every preset of every machine. */
        val MODELS = ALL.flatMap { it.models }
        fun of(model: String) = ALL.firstOrNull { model in it.models } ?: ALL[0]
        val current get() = of(Store.get("puae_model"))
        /** The machine that really runs, once "Automatic" has been worked out. */
        val live get() = of(Store.realModel())
    }
}

/** The Kickstart ROMs that the core knows, by the file name it looks for. */
class Kick(val file: String, val title: String, val models: Set<String>, val size: Int, vararg val md5: String) {
    companion object {
        private val OLD = setOf("A500OG", "A500", "A500ECS", "A2000OG", "CDTV")
        private val MID = setOf("A600OG", "A600", "A2000")
        val ALL = listOf(
            Kick("kick31034.A1000", "Kickstart 1.1 NTSC (A1000)", emptySet(), 262144, "0b8442c311caa54fb12ec88eaaa9facf"),
            Kick("kick32034.A1000", "Kickstart 1.1 PAL (A1000)", emptySet(), 262144, "1fa1f93d3d7b51271dd1356b8b2b45a9"),
            Kick("kick33180.A500", "Kickstart 1.2 (A500, A2000)", emptySet(), 262144, "85ad74194e87c08904327de1a9443b7a"),
            Kick("kick34005.A500", "Kickstart 1.3 (A500, A2000)", OLD, 262144, "82a21c1890cae844b3df741f2762d48d"),
            Kick("kick37175.A500", "Kickstart 2.04 (A500+)", setOf("A500PLUS"), 524288, "dc10d7bdd1b6f450773dfb558477c230"),
            Kick("kick37350.A600", "Kickstart 2.05 (A600)", emptySet(), 524288, "465646c9b6729f77eea5314d1f057951"),
            Kick("kick40063.A600", "Kickstart 3.1 (A600, A2000)", MID, 524288, "e40a5dfb3d017ba8779faba30cbd1c8e"),
            Kick("kick39106.A1200", "Kickstart 3.0 (A1200)", emptySet(), 524288, "b7cc148386aa631136f510cd29e42fc3"),
            Kick("kick40068.A1200", "Kickstart 3.1 (A1200)", setOf("A1200OG", "A1200"), 524288, "646773759326fbac3b2311fd8c8793ee"),
            Kick("kick39106.A4000", "Kickstart 3.0 (A4000)", emptySet(), 524288, "9b8bdd5a3fd32c2a5a6f5b1aefc799a5"),
            Kick("kick40068.A4000", "Kickstart 3.1 (A4000)", setOf("A4030", "A4040"), 524288, "9bdedde6a4f33555b4a270c8ca53297d"),
            Kick("kick34005.CDTV", "CDTV extended ROM 1.0", setOf("CDTV"), 262144, "89da1838a24460e4b93f4f0c5d92d48d"),
            Kick("kick40060.CD32", "Kickstart 3.1 (CD32)", setOf("CD32", "CD32FR"), 524288, "5f8924d013dd57a89cf349f4cdedc6b1", "f2f241bf094168cfb9e7805dc2856433"),
            Kick("kick40060.CD32.ext", "CD32 extended ROM", setOf("CD32", "CD32FR"), 524288, "bb72565701b1b6faece07d68ea5da639"),
        )
        /** Extended ROMs belong to a Kickstart and cannot be chosen on their own. */
        val EXTENDED = setOf("kick34005.CDTV", "kick40060.CD32.ext")
        fun needed(model: String) = ALL.filter { model in it.models }
    }
}
