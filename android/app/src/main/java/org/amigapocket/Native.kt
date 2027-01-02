package org.amigapocket

/** JNI bridge to front.c. Lifecycle, state and disk calls belong on the emulation thread. */
object Native {
    init { System.loadLibrary("apfront") }

    @JvmStatic external fun setDirs(system: String, save: String, links: String)
    @JvmStatic external fun setOption(key: String, value: String)
    @JvmStatic external fun queryOptions(): String?
    @JvmStatic external fun start(content: String?): Boolean
    @JvmStatic external fun stop()
    @JvmStatic external fun runFrame(audio: ShortArray): Int
    @JvmStatic external fun fps(): Double
    @JvmStatic external fun sampleRate(): Double
    @JvmStatic external fun setFastForward(on: Boolean)
    @JvmStatic external fun coreFast(): Boolean
    @JvmStatic external fun wantsQuit(): Boolean
    @JvmStatic external fun reset(cold: Boolean)
    @JvmStatic external fun function(f: Int)
    @JvmStatic external fun vkbd(): Boolean
    @JvmStatic external fun model(): String
    @JvmStatic external fun controllers(): String?
    @JvmStatic external fun device(port: Int, type: Int)
    @JvmStatic external fun leds(): Int
    @JvmStatic external fun takeMessage(): String?
    @JvmStatic external fun stateSize(): Long
    @JvmStatic external fun saveState(path: String): Boolean
    @JvmStatic external fun loadState(path: String): Boolean
    @JvmStatic external fun diskCount(): Int
    @JvmStatic external fun diskPath(index: Int): String
    @JvmStatic external fun inserted(drive: Int): String?
    @JvmStatic external fun insert(drive: Int, path: String?): Boolean
    @JvmStatic external fun connect(drive: Int, on: Boolean)
    @JvmStatic external fun key(code: Int, down: Boolean)
    @JvmStatic external fun pad(port: Int, bits: Int)
    @JvmStatic external fun autofire(port: Int, bits: Int, pulse: Int)
    @JvmStatic external fun touch(x: Float, y: Float, phase: Int)
    @JvmStatic external fun axis(port: Int, axis: Int, value: Int)
    @JvmStatic external fun mouseMove(dx: Int, dy: Int)
    @JvmStatic external fun mouseButtons(bits: Int)
    @JvmStatic external fun releaseAll()
    @JvmStatic external fun frameSize(): Int
    @JvmStatic external fun copyFrame(out: IntArray): Int
    @JvmStatic external fun glInit()
    @JvmStatic external fun glDraw(w: Int, h: Int, filter: Int, scale: Int)
    @JvmStatic external fun aspect(): Float

    // 7Z files, from any thread
    @JvmStatic external fun sevenList(fd: Int): String?
    @JvmStatic external fun sevenExtract(fd: Int, files: IntArray, to: IntArray): Int
    /** Called by sevenExtract with the bytes unpacked since the last time. False stops it. */
    @JvmStatic fun step(bytes: Long): Boolean = Archive.step(bytes)
}

/** libretro joypad bit positions and the key codes used outside the keyboard table. */
object Pad {
    const val B = 0; const val Y = 1; const val SELECT = 2; const val START = 3
    const val UP = 4; const val DOWN = 5; const val LEFT = 6; const val RIGHT = 7
    const val A = 8; const val X = 9; const val L1 = 10; const val R1 = 11
    const val L2 = 12; const val R2 = 13; const val L3 = 14; const val R3 = 15
}

/** The core's hotkey actions, as in its enum EMU_FUNCTIONS. */
object Fn { const val VKBD = 0; const val STATUSBAR = 1; const val JOYMOUSE = 2; const val FREEZE = 4; const val SAVE_DISK = 5; const val ASPECT = 6; const val CROP = 7; const val TURBO = 8 }

/** libretro device numbers that the app itself has to know. */
object Dev { const val AUTO = 1; const val CD32 = 517; const val LIGHTGUN = 260; const val LIGHTPEN = 516; const val NONE = 0 }
