package com.nikhil.ipadview.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

data class DisplayInfo(
    val physicalWidth:Int,val physicalHeight:Int,
    val currentWidth:Int,val currentHeight:Int,
    val physicalDensity:Int,val currentDensity:Int
) {
    val isOverridden get() = physicalWidth!=currentWidth || physicalHeight!=currentHeight || physicalDensity!=currentDensity
}

object DisplayEngine {
    private val executor=Executors.newSingleThreadExecutor()
    fun connected()=Shizuku.pingBinder()
    fun permitted()=connected() && Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED
    fun requestPermission(code:Int) { if(connected() && !permitted()) Shizuku.requestPermission(code) }

    fun run(command:String, callback:(Result<String>)->Unit) {
        executor.execute {
            try {
                check(connected()) { "Shizuku service is not running." }
                check(permitted()) { "Grant iPad View Pro permission in Shizuku." }
                val api=Class.forName("rikka.shizuku.Shizuku")
                val method=api.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
                method.isAccessible=true
                val process=method.invoke(null, arrayOf("sh","-c",command), null, null) as Process
                val output=process.inputStream.bufferedReader().use { it.readText() }
                val error=process.errorStream.bufferedReader().use { it.readText() }
                val code=process.waitFor()
                check(code==0) { error.ifBlank { output }.ifBlank { "Command failed: $code" } }
                callback(Result.success(output))
            } catch(t:Throwable) { callback(Result.failure(t)) }
        }
    }

    fun read(callback:(Result<DisplayInfo>)->Unit)=run("wm size; wm density") { r ->
        callback(r.mapCatching { parse(it) })
    }

    private fun parse(raw:String):DisplayInfo {
        fun pair(pattern:String)=Regex(pattern).find(raw)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val p=pair("Physical size:\\s*(\\d+)x(\\d+)") ?: error("Physical size unavailable: $raw")
        val o=pair("Override size:\\s*(\\d+)x(\\d+)")
        val pd=Regex("Physical density:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toInt() ?: error("Physical density unavailable")
        val od=Regex("Override density:\\s*(\\d+)").find(raw)?.groupValues?.get(1)?.toInt() ?: pd
        return DisplayInfo(p.first,p.second,o?.first?:p.first,o?.second?:p.second,pd,od)
    }

    fun calculate(i:DisplayInfo,a:Int,b:Int,scale:Int):Triple<Int,Int,Int> {
        require(a in 1..20 && b in 1..20 && scale in 50..100)
        val short=minOf(i.physicalWidth,i.physicalHeight)
        val long=maxOf(i.physicalWidth,i.physicalHeight)
        var s=short
        var l=(short.toDouble()*a/b).toInt()
        if(l>long){l=long;s=(long.toDouble()*b/a).toInt()}
        fun even(v:Int)=(v.coerceAtLeast(2)/2)*2
        s=even(s*scale/100); l=even(l*scale/100)
        val portrait=i.physicalWidth<=i.physicalHeight
        val w=if(portrait)s else l
        val h=if(portrait)l else s
        val d=(i.physicalDensity.toDouble()*w/i.physicalWidth).toInt().coerceIn(120,1000)
        return Triple(w,h,d)
    }

    fun apply(w:Int,h:Int,d:Int,callback:(Result<DisplayInfo>)->Unit) {
        require(w in 320..10000 && h in 320..10000 && d in 120..1000)
        run("wm size ${w}x${h} && wm density $d") { r ->
            if(r.isFailure) callback(Result.failure(r.exceptionOrNull()!!)) else read(callback)
        }
    }
    fun reset(callback:(Result<DisplayInfo>)->Unit) {
        run("wm size reset && wm density reset") { r ->
            if(r.isFailure) callback(Result.failure(r.exceptionOrNull()!!)) else read(callback)
        }
    }
}
