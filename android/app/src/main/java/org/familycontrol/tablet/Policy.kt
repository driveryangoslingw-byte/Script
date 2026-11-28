package org.familycontrol.tablet

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class Admin:DeviceAdminReceiver()
object Policy {
 private fun prefs(c:Context)=c.getSharedPreferences("policy",0)
 private fun dpm(c:Context)=c.getSystemService(DevicePolicyManager::class.java)
 fun admin(c:Context)=ComponentName(c,Admin::class.java)
 fun owner(c:Context)=dpm(c).isDeviceOwnerApp(c.packageName)
 fun active(c:Context)=dpm(c).isAdminActive(admin(c))
 fun usage(c:Context):Boolean {
  val ops=c.getSystemService(AppOpsManager::class.java)
  return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),c.packageName)==AppOpsManager.MODE_ALLOWED
 }
 private fun entries(c:Context)=c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0).distinctBy{it.activityInfo.packageName}.sortedBy{it.loadLabel(c.packageManager).toString().lowercase()}
 private fun allowed(c:Context,p:String):Boolean {
  val info=entries(c).firstOrNull{it.activityInfo.packageName==p}?.activityInfo?.applicationInfo?:return false
  // Do not suspend system components, Tailscale, or this controller.
  return p!=c.packageName&&p!="com.tailscale.ipn"&&info.flags and ApplicationInfo.FLAG_SYSTEM==0&&info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP==0
 }
 private fun rules(c:Context)=JSONObject(prefs(c).getString("rules","{}")?:"{}")
 private fun store(c:Context,j:JSONObject){check(prefs(c).edit().putString("rules",j.toString()).commit())}
 fun used(c:Context):Map<String,Long> {
  if(!usage(c))return emptyMap()
  val manager=c.getSystemService(UsageStatsManager::class.java)
  val now=System.currentTimeMillis();val start=LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
  val events=manager.queryEvents(start-86400000L,now)?:return emptyMap()
  val resumed=mutableMapOf<String,Long>();val result=mutableMapOf<String,Long>()
  fun finish(p:String,at:Long){val begin=resumed.remove(p)?:return;val duration=(at-maxOf(begin,start)).coerceAtLeast(0);result[p]=(result[p]?:0)+duration}
  val e=UsageEvents.Event()
  while(events.hasNextEvent()){
   events.getNextEvent(e)
   when(e.eventType){
    UsageEvents.Event.ACTIVITY_RESUMED->resumed.putIfAbsent(e.packageName,e.timeStamp)
    UsageEvents.Event.ACTIVITY_PAUSED,UsageEvents.Event.ACTIVITY_STOPPED->finish(e.packageName,e.timeStamp)
    UsageEvents.Event.SCREEN_NON_INTERACTIVE,UsageEvents.Event.DEVICE_SHUTDOWN->resumed.keys.toList().forEach{finish(it,e.timeStamp)}
   }
  }
  resumed.keys.toList().forEach{finish(it,now)}
  return result.mapValues{it.value/1000}
 }
 private fun isBlocked(rule:JSONObject,seconds:Long):Boolean {
  if(rule.optBoolean("manual"))return true
  val mins=rule.optInt("minutes")
  if(mins>0&&seconds>=mins*60L)return true
  val f=rule.optString("from");val t=rule.optString("to")
  if(f.isNotEmpty()&&t.isNotEmpty()){
   val a=LocalTime.parse(f);val b=LocalTime.parse(t);val n=LocalTime.now()
   return if(a<b)n>=a&&n<b else n>=a||n<b
  }
  return false
 }
 @Synchronized fun apply(c:Context):List<String>{
  if(!owner(c))return emptyList()
  val j=rules(c);val used=used(c);val errors=mutableListOf<String>()
  for(p in j.keys()){
   if(!allowed(c,p))continue
   try{
    val want=isBlocked(j.getJSONObject(p),used[p]?:0)
    val manager=dpm(c)
    if(manager.isPackageSuspended(admin(c),p)!=want){
     val rejected=manager.setPackagesSuspended(admin(c),arrayOf(p),want)
     if(rejected.isNotEmpty())errors.add(p)
    }
   }catch(_:Exception){errors.add(p)}
  }
  return errors
 }
 @Synchronized fun command(c:Context,cmd:JSONObject):JSONObject {
  val id=cmd.getString("id")
  val ack=JSONObject().put("id",id)
  try{
   require(SecureLink.load(c)!=null){"Pairing revoked"}
   when(cmd.getString("type")){
    "lock"->{require(active(c)){"Enable Device Admin first"};dpm(c).lockNow()}
    "stopShare"->c.stopService(Intent(c,ShareService::class.java))
    "manual","rule"->{
     require(owner(c)){"Device Owner required"}
     val p=cmd.getString("package");require(allowed(c,p)){"App is not eligible for suspension"}
     val all=rules(c);val rule=all.optJSONObject(p)?:JSONObject()
     if(cmd.getString("type")=="manual")rule.put("manual",cmd.getBoolean("blocked"))
     else{
      val m=cmd.getInt("minutes");val f=cmd.optString("from");val t=cmd.optString("to")
      require(m in 0..1440);require(m==0||usage(c)){"Grant usage access first"}
      require((f.isEmpty()&&t.isEmpty())||(f.isNotEmpty()&&t.isNotEmpty()&&LocalTime.parse(f)!=LocalTime.parse(t)))
      rule.put("minutes",m).put("from",f).put("to",t)
     }
     all.put(p,rule);store(c,all)
     require(p !in apply(c)){"Android rejected package suspension; rule stored for retry"}
    }
    else->error("Unknown command")
   }
   ack.put("ok",true).put("message","Applied")
  }catch(e:Exception){ack.put("ok",false).put("message",e.message?:"Android rejected action")}
  return ack
 }
 @Synchronized fun clear(c:Context):List<String>{
  val failed=mutableListOf<String>();val j=rules(c)
  if(owner(c))for(p in j.keys())try{
   if(dpm(c).setPackagesSuspended(admin(c),arrayOf(p),false).isNotEmpty())failed.add(p)
  }catch(_:Exception){failed.add(p)}
  if(failed.isEmpty())store(c,JSONObject())
  else {val keep=JSONObject();failed.forEach{keep.put(it,JSONObject())};store(c,keep)}
  return failed
 }
 fun status(c:Context):JSONObject{
  val apps=JSONArray();val usage=used(c)
  for(e in entries(c)){
   val p=e.activityInfo.packageName
   val suspended=try{owner(c)&&dpm(c).isPackageSuspended(admin(c),p)}catch(_:Exception){false}
   apps.put(JSONObject().put("package",p).put("label",e.loadLabel(c.packageManager).toString()).put("suspended",suspended).put("usedSeconds",usage[p]?:0))
  }
  return JSONObject().put("name",Build.MANUFACTURER+" "+Build.MODEL).put("battery",c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)).put("owner",owner(c)).put("admin",active(c)).put("usage",usage(c)).put("sharing",ShareService.sharing).put("apps",apps)
 }
 fun describe(c:Context):String{
  val j=rules(c);val b=StringBuilder()
  for(p in j.keys()){val r=j.getJSONObject(p);b.append(p).append("\n").append(if(r.optBoolean("manual"))"Manually blocked" else "Manual block off").append(" • ").append(r.optInt("minutes")).append(" min/day")
   if(r.optString("from").isNotEmpty())b.append(" • ").append(r.optString("from")).append("–").append(r.optString("to"))
   b.append("\n\n")
  }
  return if(b.isEmpty())"No configured restrictions." else b.toString()
 }
}