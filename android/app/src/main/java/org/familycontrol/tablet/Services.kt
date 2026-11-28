package org.familycontrol.tablet

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.os.SystemClock
import android.util.DisplayMetrics
import android.app.job.JobService
import android.app.job.JobScheduler
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.annotation.TargetApi
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object Notices {
 fun show(c:Context,channel:String,title:String,body:String,stop:Class<out Service>?=null):Notification{
  val nm=c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  if(Build.VERSION.SDK_INT>=26)nm.createNotificationChannel(NotificationChannel(channel,title,NotificationManager.IMPORTANCE_LOW))
  val open=PendingIntent.getActivity(c,1,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  val builder=if(Build.VERSION.SDK_INT>=26)Notification.Builder(c,channel)else Notification.Builder(c)
  val b=builder.setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle(title).setContentText(body).setContentIntent(open).setOngoing(true)
  if(stop!=null){val p=PendingIntent.getService(c,2,Intent(c,stop).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT);b.addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Stop sharing",p).build())}
  return b.build()
 }
}
object LocalWorker {
 fun schedule(c:Context){val scheduler=c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
  scheduler.schedule(JobInfo.Builder(313,ComponentName(c,LocalJob::class.java)).setPeriodic(15*60*1000L).setPersisted(true).build())
 }
}
class LocalJob:JobService(){
 override fun onStartJob(p:JobParameters):Boolean{Thread{try{Policy.apply(this)}catch(_:Exception){}finally{jobFinished(p,false)}}.start();return true}
 override fun onStopJob(p:JobParameters)=true
}
fun startVisible(c:Context,i:Intent){if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i)else c.startService(i)}
fun stopNotice(s:Service){if(Build.VERSION.SDK_INT>=24)s.stopForeground(Service.STOP_FOREGROUND_REMOVE)else s.stopForeground(true)}
class Boot:BroadcastReceiver(){
 override fun onReceive(c:Context,i:Intent){
  if(i.action!=Intent.ACTION_BOOT_COMPLETED)return
  LocalWorker.schedule(c)
  if(SecureLink.load(c)!=null&&(Build.VERSION.SDK_INT<=30||Policy.owner(c)))try{startVisible(c,Intent(c,LinkService::class.java))}catch(_:Exception){}
 }
}
class LinkService:Service(){
 companion object{@Volatile var state="Disconnected";@Volatile var hardwareAvailable=false}
 @Volatile private var running=false
 private var thread:Thread?=null
 override fun onBind(i:Intent?)=null
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(SecureLink.load(this)==null){stopSelf();return START_NOT_STICKY}
  val n=Notices.show(this,"link","Family Control connected","Device policy connection and local restrictions")
  if(Build.VERSION.SDK_INT>=34)startForeground(10,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)else startForeground(10,n)
  if(running)return START_STICKY
  running=true;LocalWorker.schedule(this)
  thread=Thread{
   val p=getSharedPreferences("link_state",0)
   var last:JSONObject?=try{p.getString("ack",null)?.let{JSONObject(it)}}catch(_:Exception){null}
   while(running){
    val pairing=SecureLink.load(this)?:break
    try{
     Policy.apply(this)
     val req=JSONObject().put("status",Policy.status(this)).put("ack",last?:JSONObject.NULL)
     val result=JSONObject(String(SecureLink.post(pairing,"/poll",req.toString().toByteArray()),Charsets.UTF_8))
     state="Connected";hardwareAvailable=result.optBoolean("h264")
     val cmd=result.optJSONObject("command")
     if(cmd!=null&&cmd.optString("id")!=last?.optString("id")&&running&&SecureLink.load(this)?.token==pairing.token){
      last=Policy.command(this,cmd);p.edit().putString("ack",last.toString()).commit()
     }else if(cmd==null&&last!=null){last=null;p.edit().remove("ack").commit()}
    }catch(_:Revoked){
     state="Pairing revoked";stopService(Intent(this,ShareService::class.java));SecureLink.clear(this);Policy.clear(this);p.edit().clear().commit();break
    }catch(e:Exception){state="Offline — reconnecting";try{Policy.apply(this)}catch(_:Exception){}}
    try{Thread.sleep(4000)}catch(_:InterruptedException){break}
   }
   running=false;stopSelf()
  }.also{it.start()}
  return START_STICKY
 }
 override fun onDestroy(){running=false;thread?.interrupt();state="Disconnected";hardwareAvailable=false;stopNotice(this);super.onDestroy()}
}
class ShareService:Service(){
 companion object{@Volatile var sharing=false}
 private var projection:MediaProjection?=null;private var display:VirtualDisplay?=null;private var reader:ImageReader?=null
 private var handlerThread:HandlerThread?=null;private var handler:Handler?=null
 private var width=0;private var height=0;private var lastFrame=0L;private var failures=0;private var resolution=720;private var quality=55;private var rotation=-1;private var hardwareRequested=false;private var encoder:HardwareCapture?=null
 override fun onBind(i:Intent?)=null
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
  if(sharing)return START_NOT_STICKY
  val data=if(Build.VERSION.SDK_INT>=33)i?.getParcelableExtra("data",Intent::class.java)else @Suppress("DEPRECATION") i?.getParcelableExtra<Intent>("data")
  if(data==null||i?.getIntExtra("result",0)!=Activity.RESULT_OK||SecureLink.load(this)==null){stopSelf();return START_NOT_STICKY}
  val notice=Notices.show(this,"share","Screen sharing active","Your screen is being shared with the paired computer.",ShareService::class.java)
  if(Build.VERSION.SDK_INT>=29)startForeground(11,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)else startForeground(11,notice)
  try{
   hardwareRequested=i?.getBooleanExtra("hardware",false)==true&&LinkService.hardwareAvailable
   resolution=i?.getIntExtra("resolution",720)?.coerceIn(480,1080)?:720;quality=i?.getIntExtra("quality",55)?.coerceIn(20,90)?:55
   val metrics=screenMetrics()
   val scale=minOf(1.0,resolution.toDouble()/minOf(metrics.widthPixels,metrics.heightPixels))
   width=(metrics.widthPixels*scale).toInt().coerceAtLeast(2);height=(metrics.heightPixels*scale).toInt().coerceAtLeast(2)
   handlerThread=HandlerThread("screen-stream").apply{start()};handler=Handler(handlerThread!!.looper)
   projection=(getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(Activity.RESULT_OK,data)
   projection!!.registerCallback(object:MediaProjection.Callback(){override fun onStop(){stopSelf()}},Handler(Looper.getMainLooper()))
   val surface=captureSurface()
   sharing=true
   display=projection!!.createVirtualDisplay("Family Control sharing",width,height,metrics.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,surface,null,handler)
   handler?.post(drainEncoder)
   rotation=screenRotation();handler?.postDelayed(orientationCheck,500)
  }catch(_:Exception){stopSelf()}
  return START_NOT_STICKY
 }
 @Suppress("DEPRECATION")
 private fun screenMetrics():DisplayMetrics=DisplayMetrics().also{(getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(it)}
 @Suppress("DEPRECATION")
 private fun screenRotation()=(getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation
 private fun captureSurface():android.view.Surface{
  if(hardwareRequested){
   try{width=(width/2)*2;height=(height/2)*2;encoder=HardwareCapture(this,width,height,quality);return encoder!!.surface}
   catch(_:Exception){hardwareRequested=false;encoder=null}
  }
  reader=createReader();return reader!!.surface
 }
 private val drainEncoder=object:Runnable{override fun run(){
  if(!sharing)return
  try{encoder?.drain()}catch(_:Revoked){stopSelf();return}catch(_:Exception){
   try{display?.setSurface(null);encoder?.close();encoder=null;hardwareRequested=false;reader=createReader();display?.setSurface(reader!!.surface)}catch(_:Exception){stopSelf();return}
  }
  handler?.postDelayed(this,30)
 }}
 private fun createReader():ImageReader{
  val r=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)
   r.setOnImageAvailableListener({source->
    val img=try{source.acquireLatestImage()}catch(_:Exception){null}?:return@setOnImageAvailableListener
    if(source!==reader||!sharing||SystemClock.elapsedRealtime()-lastFrame<400){img.close();return@setOnImageAvailableListener}
    lastFrame=SystemClock.elapsedRealtime()
    var wide:Bitmap?=null;var crop:Bitmap?=null
    try{
     val plane=img.planes[0];val padded=plane.rowStride/plane.pixelStride
     wide=Bitmap.createBitmap(padded,img.height,Bitmap.Config.ARGB_8888);wide.copyPixelsFromBuffer(plane.buffer)
     crop=Bitmap.createBitmap(wide,0,0,img.width,img.height)
     val bytes=ByteArrayOutputStream().use{crop!!.compress(Bitmap.CompressFormat.JPEG,quality,it);it.toByteArray()}
     val pairing=SecureLink.load(this)?:throw Revoked()
     SecureLink.post(pairing,"/frame",bytes,content="image/jpeg");failures=0
    }catch(_:Revoked){stopSelf()}catch(_:Exception){failures++;if(failures>=15)stopSelf()}
    finally{if(crop!==wide)crop?.recycle();wide?.recycle();img.close()}
   },handler)

  return r
 }
 private val orientationCheck=object:Runnable{override fun run(){
  if(!sharing)return
  if(!androidx.core.app.NotificationManagerCompat.from(this@ShareService).areNotificationsEnabled()){stopSelf();return}
  try{val current=screenRotation();if(current!=rotation){
   rotation=current;val metrics=screenMetrics();val scale=minOf(1.0,resolution.toDouble()/minOf(metrics.widthPixels,metrics.heightPixels))
   width=(metrics.widthPixels*scale).toInt().coerceAtLeast(2);height=(metrics.heightPixels*scale).toInt().coerceAtLeast(2)
   display?.setSurface(null);encoder?.close();encoder=null;reader?.close();reader=null;val next=captureSurface();display?.resize(width,height,metrics.densityDpi);display?.setSurface(next)
  }}catch(_:Exception){stopSelf();return}
  handler?.postDelayed(this,500)
 }}
 override fun onDestroy(){sharing=false;handler?.removeCallbacks(orientationCheck);handler?.removeCallbacks(drainEncoder);try{display?.release();encoder?.close();reader?.close();projection?.stop()}catch(_:Exception){};handlerThread?.quitSafely();stopNotice(this);super.onDestroy()}
}