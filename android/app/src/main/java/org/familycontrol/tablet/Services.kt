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
import androidx.work.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

object Notices {
 fun show(c:Context,channel:String,title:String,body:String,stop:Class<out Service>?=null):Notification{
  val nm=c.getSystemService(NotificationManager::class.java)
  nm.createNotificationChannel(NotificationChannel(channel,title,NotificationManager.IMPORTANCE_LOW))
  val open=PendingIntent.getActivity(c,1,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  val b=Notification.Builder(c,channel).setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle(title).setContentText(body).setContentIntent(open).setOngoing(true)
  if(stop!=null){val p=PendingIntent.getService(c,2,Intent(c,stop).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT);b.addAction(Notification.Action.Builder(null,"Stop sharing",p).build())}
  return b.build()
 }
}
class LocalWorker(c:Context,p:WorkerParameters):Worker(c,p){
 override fun doWork():Result=try{Policy.apply(applicationContext);Result.success()}catch(_:Exception){Result.retry()}
 companion object{
  fun schedule(c:Context){WorkManager.getInstance(c).enqueueUniquePeriodicWork("local-policy",ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<LocalWorker>(15,TimeUnit.MINUTES).build())}
 }
}
class Boot:BroadcastReceiver(){
 override fun onReceive(c:Context,i:Intent){
  if(i.action!=Intent.ACTION_BOOT_COMPLETED)return
  LocalWorker.schedule(c)
  if(SecureLink.load(c)!=null&&Policy.owner(c))try{c.startForegroundService(Intent(c,LinkService::class.java))}catch(_:Exception){}
 }
}
class LinkService:Service(){
 companion object{@Volatile var state="Disconnected"}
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
     state="Connected"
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
 override fun onDestroy(){running=false;thread?.interrupt();state="Disconnected";stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
}
class ShareService:Service(){
 companion object{@Volatile var sharing=false}
 private var projection:MediaProjection?=null;private var display:VirtualDisplay?=null;private var reader:ImageReader?=null
 private var handlerThread:HandlerThread?=null;private var handler:Handler?=null
 private var width=0;private var height=0;private var lastFrame=0L;private var failures=0
 override fun onBind(i:Intent?)=null
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
  if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
  if(sharing)return START_NOT_STICKY
  val data=if(Build.VERSION.SDK_INT>=33)i?.getParcelableExtra("data",Intent::class.java)else @Suppress("DEPRECATION") i?.getParcelableExtra<Intent>("data")
  if(data==null||i?.getIntExtra("result",0)!=Activity.RESULT_OK||SecureLink.load(this)==null){stopSelf();return START_NOT_STICKY}
  startForeground(11,Notices.show(this,"share","Screen sharing active","Your screen is being shared with the paired computer.",ShareService::class.java),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
  try{
   val metrics=resources.displayMetrics
   val scale=minOf(1.0,720.0/minOf(metrics.widthPixels,metrics.heightPixels))
   width=(metrics.widthPixels*scale).toInt();height=(metrics.heightPixels*scale).toInt()
   handlerThread=HandlerThread("screen-stream").apply{start()};handler=Handler(handlerThread!!.looper)
   projection=getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK,data)
   projection!!.registerCallback(object:MediaProjection.Callback(){override fun onStop(){stopSelf()}},Handler(Looper.getMainLooper()))
   reader=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,2)
   reader!!.setOnImageAvailableListener({source->
    val img=try{source.acquireLatestImage()}catch(_:Exception){null}?:return@setOnImageAvailableListener
    if(!sharing||SystemClock.elapsedRealtime()-lastFrame<400){img.close();return@setOnImageAvailableListener}
    lastFrame=SystemClock.elapsedRealtime()
    var wide:Bitmap?=null;var crop:Bitmap?=null
    try{
     val plane=img.planes[0];val padded=plane.rowStride/plane.pixelStride
     wide=Bitmap.createBitmap(padded,height,Bitmap.Config.ARGB_8888);wide.copyPixelsFromBuffer(plane.buffer)
     crop=Bitmap.createBitmap(wide,0,0,width,height)
     val bytes=ByteArrayOutputStream().use{crop!!.compress(Bitmap.CompressFormat.JPEG,55,it);it.toByteArray()}
     val pairing=SecureLink.load(this)?:throw Revoked()
     SecureLink.post(pairing,"/frame",bytes,content="image/jpeg");failures=0
    }catch(_:Revoked){stopSelf()}catch(_:Exception){failures++;if(failures>=5)stopSelf()}
    finally{if(crop!==wide)crop?.recycle();wide?.recycle();img.close()}
   },handler)
   sharing=true
   display=projection!!.createVirtualDisplay("Family Control sharing",width,height,metrics.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader!!.surface,null,handler)
  }catch(_:Exception){stopSelf()}
  return START_NOT_STICKY
 }
 override fun onDestroy(){sharing=false;try{display?.release();reader?.close();projection?.stop()}catch(_:Exception){};handlerThread?.quitSafely();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
}