package com.nikhil.ipadview.shizuku

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rikka.shizuku.Shizuku

private val Bg=Color(0xFF090B12)
private val CardBg=Color(0xFF151A27)
private val Purple=Color(0xFF9B8CFF)
private val Mint=Color(0xFF70E1D1)
private val Muted=Color(0xFF9299AC)

class MainActivity:ComponentActivity(){
    private var connected by mutableStateOf(false)
    private var allowed by mutableStateOf(false)
    private var info by mutableStateOf<DisplayInfo?>(null)
    private var status by mutableStateOf("Start Shizuku, then connect.")
    private var working by mutableStateOf(false)
    private val grantListener=Shizuku.OnRequestPermissionResultListener { request,result ->
        if(request==401){allowed=result==android.content.pm.PackageManager.PERMISSION_GRANTED;if(allowed)refresh()}
    }
    private val binderListener=Shizuku.OnBinderReceivedListener { connected=true;allowed=DisplayEngine.permitted();if(allowed)refresh() }
    private val deadListener=Shizuku.OnBinderDeadListener { connected=false;allowed=false;info=null;status="Shizuku disconnected." }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        Shizuku.addRequestPermissionResultListener(grantListener)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addBinderDeadListener(deadListener)
        connected=DisplayEngine.connected();allowed=DisplayEngine.permitted()
        if(allowed)refresh()
        setContent { AppScreen() }
    }
    override fun onDestroy(){
        Shizuku.removeRequestPermissionResultListener(grantListener)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(deadListener)
        super.onDestroy()
    }
    private fun refresh(){DisplayEngine.read { r->runOnUiThread { r.onSuccess{info=it;status="Display info refreshed."}.onFailure{status=it.message?:"Unable to read display."} } }}
    private fun apply(a:Int,b:Int,scale:Int){
        val current=info?:return
        val (w,h,d)=DisplayEngine.calculate(current,a,b,scale)
        working=true;status="Applying ${w} × ${h}…"
        DisplayEngine.apply(w,h,d){r->runOnUiThread{working=false;r.onSuccess{info=it;status="Applied ${it.currentWidth} × ${it.currentHeight}."}.onFailure{status="Apply failed: ${it.message}"}}}
    }
    private fun restore(){
        working=true;status="Restoring device defaults…"
        DisplayEngine.reset{r->runOnUiThread{working=false;r.onSuccess{info=it;status="Original display restored."}.onFailure{status="Restore failed: ${it.message}"}}}
    }
    @Composable private fun AppScreen(){
        var ratioIndex by remember{mutableIntStateOf(0)}
        var scale by remember{mutableIntStateOf(100)}
        var customW by remember{mutableStateOf("4")}
        var customH by remember{mutableStateOf("3")}
        val context=LocalContext.current
        val presets=listOf("iPad 4:3" to (4 to 3),"3:2" to (3 to 2),"16:10" to (16 to 10),"16:9" to (16 to 9),"Custom" to null)
        val pair=presets[ratioIndex].second?:((customW.toIntOrNull()?:4) to (customH.toIntOrNull()?:3))
        val ready=connected&&allowed&&info!=null
        MaterialTheme(colorScheme=darkColorScheme(primary=Purple,secondary=Mint,background=Bg,surface=CardBg,onSurface=Color.White)){
            Surface(Modifier.fillMaxSize(),color=Bg){
                Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){Text("iPad View",fontSize=30.sp,fontWeight=FontWeight.Bold);Text("SHIZUKU EDITION",color=Purple,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)}
                        Box(Modifier.size(46.dp).clip(CircleShape).background(CardBg),contentAlignment=Alignment.Center){Text("IV",color=Purple,fontWeight=FontWeight.Bold)}
                    }
                    Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(22.dp)){
                        Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Box(Modifier.size(9.dp).clip(CircleShape).background(if(connected)Mint else Color(0xFFFFB86B)))
                                Spacer(Modifier.width(9.dp));Text(if(connected)"Shizuku service connected" else "Shizuku not running",fontWeight=FontWeight.SemiBold)
                            }
                            Text(when{!connected->"Open Shizuku and start its service with Wireless debugging.";!allowed->"Shizuku is running. Grant permission to this app.";else->"Permission granted. Ready to control display."},color=Muted,fontSize=13.sp)
                            if(!connected){
                                Button(onClick={context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let(context::startActivity)?:run{status="Install Shizuku from its official source."}},modifier=Modifier.fillMaxWidth()){Text("Open Shizuku")}
                                OutlinedButton(onClick={context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))},modifier=Modifier.fillMaxWidth()){Text("Developer options")}
                            }else if(!allowed){
                                Button(onClick={DisplayEngine.requestPermission(401)},modifier=Modifier.fillMaxWidth()){Text("Grant Shizuku permission")}
                            }else{
                                OutlinedButton(onClick={refresh()},modifier=Modifier.fillMaxWidth()){Text("Refresh display")}
                            }
                        }
                    }
                    Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(22.dp)){
                        Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Text("DISPLAY STATUS",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
                            val d=info
                            if(d==null)Text("Waiting for Shizuku permission…",color=Muted)
                            else{
                                Text("Physical  ${d.physicalWidth} × ${d.physicalHeight}",color=Muted,fontSize=13.sp)
                                Text("${d.currentWidth} × ${d.currentHeight}",fontSize=23.sp,fontWeight=FontWeight.Bold)
                                Text("${d.currentDensity} dpi",color=Muted,fontSize=13.sp)
                                Text(if(d.isOverridden)"CUSTOM DISPLAY ACTIVE" else "ORIGINAL DISPLAY",color=if(d.isOverridden)Mint else Muted,fontSize=11.sp,fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                    Text("DISPLAY PROFILE",color=Muted,fontSize=11.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        presets.forEachIndexed{index,p->FilterChip(selected=ratioIndex==index,onClick={ratioIndex=index},label={Text(p.first)})}
                    }
                    if(ratioIndex==4)Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        OutlinedTextField(customW,{customW=it.filter(Char::isDigit).take(2)},label={Text("Width")},modifier=Modifier.weight(1f),singleLine=true)
                        OutlinedTextField(customH,{customH=it.filter(Char::isDigit).take(2)},label={Text("Height")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    Card(colors=CardDefaults.cardColors(containerColor=CardBg),shape=RoundedCornerShape(22.dp)){
                        Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Row(verticalAlignment=Alignment.CenterVertically){Text("Render scale",modifier=Modifier.weight(1f),fontWeight=FontWeight.SemiBold);Text("$scale%",color=Purple,fontWeight=FontWeight.Bold)}
                            Slider(value=scale.toFloat(),onValueChange={scale=it.toInt()},valueRange=60f..100f,steps=7)
                            Text("Scale changes logical resolution; it does not guarantee higher game FPS.",color=Muted,fontSize=12.sp)
                        }
                    }
                    Button(onClick={apply(pair.first,pair.second,scale)},enabled=ready&&!working&&pair.first in 1..20&&pair.second in 1..20,modifier=Modifier.fillMaxWidth().height(56.dp),shape=RoundedCornerShape(16.dp)){Text(if(working)"PLEASE WAIT…" else "APPLY iPAD VIEW",fontWeight=FontWeight.Bold)}
                    OutlinedButton(onClick={restore()},enabled=ready&&!working&&(info?.isOverridden==true),modifier=Modifier.fillMaxWidth().height(52.dp),shape=RoundedCornerShape(16.dp)){Text("RESTORE ORIGINAL DISPLAY",color=Mint,fontWeight=FontWeight.Bold)}
                    Text(status,color=Muted,fontSize=12.sp)
                    Text("Only display size and density are changed. No game files are edited. Keep Shizuku running while applying profiles. You can reset the display from Android safe mode or ADB if a profile makes the screen difficult to use.",color=Muted,fontSize=11.sp,lineHeight=16.sp)
                }
            }
        }
    }
}
