package com.nikhil.ipadview

import android.content.Context
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("ipadview", Context.MODE_PRIVATE)

    var ratioIdx: Int
        get() = sp.getInt("ratioIdx", 0).coerceIn(0, PRESETS.lastIndex)
        set(v) = sp.edit().putInt("ratioIdx", v).apply()

    var scale: Int
        get() = sp.getInt("scale", 100)
        set(v) = sp.edit().putInt("scale", v).apply()

    var customA: Int
        get() = sp.getInt("customA", 4)
        set(v) = sp.edit().putInt("customA", v).apply()

    var customB: Int
        get() = sp.getInt("customB", 3)
        set(v) = sp.edit().putInt("customB", v).apply()

    /** Landscape ratio as (long, short). */
    fun ratio(): Pair<Int, Int> {
        val p = PRESETS[ratioIdx]
        return if (p.second == null) {
            val a = max(customA, customB).coerceAtLeast(1)
            val b = min(customA, customB).coerceAtLeast(1)
            a to b
        } else p.second!!
    }

    companion object {
        val PRESETS: List<Pair<String, Pair<Int, Int>?>> = listOf(
            "iPad 4:3" to (4 to 3),
            "3:2" to (3 to 2),
            "16:10" to (16 to 10),
            "16:9" to (16 to 9),
            "Custom" to null,
        )
        val SCALES = listOf(100, 90, 80, 70, 60)
    }
}

object DisplayController {

    data class Info(
        val physW: Int, val physH: Int,
        val curW: Int, val curH: Int,
        val physD: Int, val curD: Int,
    ) {
        val overridden: Boolean get() = curW != physW || curH != physH
    }

    fun read(cb: (Info?) -> Unit) {
        ShizukuBridge.exec("wm size; wm density") { out -> cb(parse(out)) }
    }

    private fun parse(out: String): Info? {
        val phys = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(out) ?: return null
        val ov = Regex("Override size:\\s*(\\d+)x(\\d+)").find(out)
        val pd = Regex("Physical density:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: 420
        val od = Regex("Override density:\\s*(\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: pd
        val pw = phys.groupValues[1].toInt()
        val ph = phys.groupValues[2].toInt()
        val cw = ov?.groupValues?.get(1)?.toInt() ?: pw
        val ch = ov?.groupValues?.get(2)?.toInt() ?: ph
        return Info(pw, ph, cw, ch, pd, od)
    }

    /** Target size in the device's natural orientation for a landscape ratio a:b. */
    fun target(info: Info, a: Int, b: Int, scalePct: Int): Triple<Int, Int, Int> {
        val short = min(info.physW, info.physH)
        val long = max(info.physW, info.physH)
        var s = short
        var l = (short * a.toDouble() / b).roundToInt()
        if (l > long) {
            l = long
            s = (long * b.toDouble() / a).roundToInt()
        }
        s = even(s * scalePct / 100)
        l = even(l * scalePct / 100)
        val portrait = info.physW <= info.physH
        val w = if (portrait) s else l
        val h = if (portrait) l else s
        val dens = max(120, (info.physD * w.toDouble() / info.physW).roundToInt())
        return Triple(w, h, dens)
    }

    private fun even(v: Int) = max(2, v - v % 2)

    fun enable(a: Int, b: Int, scalePct: Int, cb: (Info?) -> Unit) {
        read { info ->
            if (info == null) {
                cb(null)
                return@read
            }
            val (w, h, d) = target(info, a, b, scalePct)
            ShizukuBridge.exec("wm size ${w}x${h}; wm density $d") { read(cb) }
        }
    }

    fun disable(cb: (Info?) -> Unit) {
        ShizukuBridge.exec("wm size reset; wm density reset") { read(cb) }
    }
}
