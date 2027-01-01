package org.amigapocket

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/** Physical keyboards and game controllers. */
object HardInput {
    private val MAP: Map<Int, Int> = HashMap<Int, Int>().apply {
        for (i in 0..25) put(KeyEvent.KEYCODE_A + i, 97 + i)
        for (i in 0..9) { put(KeyEvent.KEYCODE_0 + i, 48 + i); put(KeyEvent.KEYCODE_NUMPAD_0 + i, 256 + i) }
        for (i in 0..11) put(KeyEvent.KEYCODE_F1 + i, 282 + i)
        putAll(mapOf(
            KeyEvent.KEYCODE_DEL to 8, KeyEvent.KEYCODE_TAB to 9, KeyEvent.KEYCODE_ENTER to 13, KeyEvent.KEYCODE_ESCAPE to 27, KeyEvent.KEYCODE_SPACE to 32,
            KeyEvent.KEYCODE_APOSTROPHE to 39, KeyEvent.KEYCODE_COMMA to 44, KeyEvent.KEYCODE_MINUS to 45, KeyEvent.KEYCODE_PERIOD to 46, KeyEvent.KEYCODE_SLASH to 47,
            KeyEvent.KEYCODE_SEMICOLON to 59, KeyEvent.KEYCODE_EQUALS to 61, KeyEvent.KEYCODE_LEFT_BRACKET to 91, KeyEvent.KEYCODE_BACKSLASH to 92,
            KeyEvent.KEYCODE_RIGHT_BRACKET to 93, KeyEvent.KEYCODE_GRAVE to 96, KeyEvent.KEYCODE_FORWARD_DEL to 127,
            KeyEvent.KEYCODE_NUMPAD_DOT to 266, KeyEvent.KEYCODE_NUMPAD_DIVIDE to 267, KeyEvent.KEYCODE_NUMPAD_MULTIPLY to 268, KeyEvent.KEYCODE_NUMPAD_SUBTRACT to 269,
            KeyEvent.KEYCODE_NUMPAD_ADD to 270, KeyEvent.KEYCODE_NUMPAD_ENTER to 271, KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN to 278, KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN to 279,
            KeyEvent.KEYCODE_DPAD_UP to 273, KeyEvent.KEYCODE_DPAD_DOWN to 274, KeyEvent.KEYCODE_DPAD_RIGHT to 275, KeyEvent.KEYCODE_DPAD_LEFT to 276,
            KeyEvent.KEYCODE_INSERT to 277, KeyEvent.KEYCODE_MOVE_HOME to 278, KeyEvent.KEYCODE_MOVE_END to 279, KeyEvent.KEYCODE_PAGE_UP to 280, KeyEvent.KEYCODE_PAGE_DOWN to 281,
            KeyEvent.KEYCODE_CAPS_LOCK to 301, KeyEvent.KEYCODE_SHIFT_RIGHT to 303, KeyEvent.KEYCODE_SHIFT_LEFT to 304, KeyEvent.KEYCODE_CTRL_RIGHT to 305,
            KeyEvent.KEYCODE_CTRL_LEFT to 306, KeyEvent.KEYCODE_ALT_RIGHT to 307, KeyEvent.KEYCODE_ALT_LEFT to 308, KeyEvent.KEYCODE_META_LEFT to 311, KeyEvent.KEYCODE_META_RIGHT to 312,
            KeyEvent.KEYCODE_BREAK to 19, KeyEvent.KEYCODE_SCROLL_LOCK to 302, KeyEvent.KEYCODE_NUM_LOCK to 300, KeyEvent.KEYCODE_SYSRQ to 316, KeyEvent.KEYCODE_HELP to 315,
            KeyEvent.KEYCODE_POUND to 35))
    }
    // Android names face buttons by letter, libretro by position on a SNES pad
    private val BUTTONS = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to Pad.B, KeyEvent.KEYCODE_BUTTON_B to Pad.A, KeyEvent.KEYCODE_BUTTON_X to Pad.Y, KeyEvent.KEYCODE_BUTTON_Y to Pad.X,
        KeyEvent.KEYCODE_BUTTON_L1 to Pad.L1, KeyEvent.KEYCODE_BUTTON_R1 to Pad.R1, KeyEvent.KEYCODE_BUTTON_L2 to Pad.L2, KeyEvent.KEYCODE_BUTTON_R2 to Pad.R2,
        KeyEvent.KEYCODE_BUTTON_THUMBL to Pad.L3, KeyEvent.KEYCODE_BUTTON_THUMBR to Pad.R3, KeyEvent.KEYCODE_BUTTON_SELECT to Pad.SELECT, KeyEvent.KEYCODE_BUTTON_START to Pad.START,
        KeyEvent.KEYCODE_DPAD_UP to Pad.UP, KeyEvent.KEYCODE_DPAD_DOWN to Pad.DOWN, KeyEvent.KEYCODE_DPAD_LEFT to Pad.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Pad.RIGHT)

    private val order = ArrayList<Int>()
    private val keys = IntArray(4); private val hat = IntArray(4)
    private fun port(dev: Int): Int { var i = order.indexOf(dev); if (i < 0) { order += dev; i = order.size - 1 }; return i % 4 }
    private fun isPad(src: Int) = src and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || src and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK

    fun key(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (isPad(e.source) || KeyEvent.isGamepadButton(e.keyCode)) {
            val b = BUTTONS[e.keyCode] ?: return false
            val p = port(e.deviceId)
            keys[p] = if (down) keys[p] or (1 shl b) else keys[p] and (1 shl b).inv()
            Emu.hardPad(p, keys[p] or hat[p])
            return true
        }
        // the extra key beside the left Shift of European keyboards arrives as a second backslash
        val k = if (e.scanCode == 86) 60 else MAP[e.keyCode] ?: return false
        if (e.repeatCount == 0) Native.key(k, down)
        return true
    }

    fun motion(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK || e.action != MotionEvent.ACTION_MOVE) return false
        val p = port(e.deviceId)
        fun ax(a: Int) = (e.getAxisValue(a) * 32767).toInt()
        Native.axis(p, 0, ax(MotionEvent.AXIS_X)); Native.axis(p, 1, ax(MotionEvent.AXIS_Y))
        Native.axis(p, 2, ax(MotionEvent.AXIS_Z)); Native.axis(p, 3, ax(MotionEvent.AXIS_RZ))
        var h = 0
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        if (hx < -0.5f) h = h or (1 shl Pad.LEFT); if (hx > 0.5f) h = h or (1 shl Pad.RIGHT)
        if (hy < -0.5f) h = h or (1 shl Pad.UP); if (hy > 0.5f) h = h or (1 shl Pad.DOWN)
        if (maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f) h = h or (1 shl Pad.L2)
        if (maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f) h = h or (1 shl Pad.R2)
        hat[p] = h
        Emu.hardPad(p, keys[p] or h)
        return true
    }
}
