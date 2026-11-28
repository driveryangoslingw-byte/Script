package org.familycontrol.tablet

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.*
import android.provider.Settings
import android.view.ViewGroup
import android.widget.*
import com.google.zxing.integration.android.IntentIntegrator

class MainActivity:Activity(){
 private var resolution=720;private var quality=55;private var hardware=false
 private lateinit var status:TextView;private lateinit var restrictions:TextView;private lateinit var panel:LinearLayout
 private val handler=Handler(Looper.getMainLooper())
 private val refresh=object:Runnable{override fun run(){update();handler.postDelayed(this,1500)}}
 private fun label(text:String,size:Float=16f):TextView=TextView(this).apply{this.text=text;textSize=size;setTextColor(Color.rgb(224,232,244));setPadding(0,10,0,10)}
 private fun button(text:String,action:()->Unit){panel.addView(Button(this).apply{this.text=text;setAllCaps(false);setOnClickListener{try{action()}catch(e:Exception){message(e.message?:"Operation failed")}}})}
 private fun message(s:String){Toast.makeText(this,s,Toast.LENGTH_LONG).show()}
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  val scroll=ScrollView(this);scroll.setBackgroundColor(Color.rgb(16,21,31));panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(32,36,32,36)};scroll.addView(panel);setContentView(scroll)
  panel.addView(label("Family Control Legacy",30f));panel.addView(label("Visible device management • Private connection"))
  status=label("");panel.addView(status)
  button("Scan pairing QR"){if(SecureLink.load(this)!=null){message("Revoke current pairing first");return@button};IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setPrompt("Scan the QR on your parent’s computer").setBeepEnabled(false).initiateScan()}
  button("Start / reconnect"){startLink()}
  button("Enable device admin (lock only)"){startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,Policy.admin(this)).putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,"Allows the paired parent to lock this tablet."))}
  button("Grant app usage access"){startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}
  button("Allow notifications"){if(Build.VERSION.SDK_INT>=33)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),60)}
  panel.addView(label("Screen resolution"))
  val sizes=Spinner(this);sizes.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,listOf("480p","720p","1080p"));sizes.setSelection(1);sizes.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:android.widget.AdapterView<*>?){};override fun onItemSelected(p:android.widget.AdapterView<*>?,v:android.view.View?,position:Int,id:Long){resolution=listOf(480,720,1080)[position]}};panel.addView(sizes)
  val q=SeekBar(this);q.max=70;q.progress=35;q.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{override fun onStartTrackingTouch(s:SeekBar?){};override fun onStopTrackingTouch(s:SeekBar?){};override fun onProgressChanged(s:SeekBar?,p:Int,fromUser:Boolean){quality=p+20}});panel.addView(label("JPEG quality"));panel.addView(q)
  val hw=CheckBox(this);hw.text="Prefer hardware H.264 (requires FFmpeg on Windows)";hw.setOnCheckedChangeListener{_,checked->hardware=checked};panel.addView(hw)
  button("Start screen sharing"){require(SecureLink.load(this)!=null){"Pair the tablet first"};require(LinkService.state=="Connected"){"Connect to the parent computer first"}
   require(androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()){"Enable notifications before sharing"}
   startActivityForResult((getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).createScreenCaptureIntent(),100)
  }
  button("Stop screen sharing"){stopService(Intent(this,ShareService::class.java))}
  panel.addView(label("Active restrictions",22f));restrictions=label("");panel.addView(restrictions)
  button("Disconnect and revoke on this tablet"){
   android.app.AlertDialog.Builder(this).setTitle("Remove pairing?").setMessage("Stops sharing, disconnects the computer and releases restrictions. Device Owner status is managed separately.").setPositiveButton("Revoke"){_,_->
    stopService(Intent(this,ShareService::class.java));stopService(Intent(this,LinkService::class.java));SecureLink.clear(this);getSharedPreferences("link_state",0).edit().clear().commit()
    val failed=Policy.clear(this);if(failed.isNotEmpty())message("Some packages could not be released; retry or contact the device administrator.");update()
   }.setNegativeButton("Cancel",null).show()
  }
  panel.addView(label("Full app restrictions require a legitimately provisioned Device Owner. Android asks for consent whenever you start sharing."))
  LocalWorker.schedule(this)
  if(SecureLink.load(this)!=null)try{startLink()}catch(_:Exception){}
 }
 private fun startLink(){require(SecureLink.load(this)!=null){"Scan the pairing QR first"};startVisible(this,Intent(this,LinkService::class.java))}
 private fun update(){status.text="Android "+Build.VERSION.RELEASE+" (API "+Build.VERSION.SDK_INT+")\nPairing: "+(if(SecureLink.load(this)!=null)"Paired" else "Not paired")+"\nConnection: "+LinkService.state+"\nDevice Owner: "+Policy.owner(this)+"\nDevice admin: "+Policy.active(this)+"\nUsage access: "+Policy.usage(this)+"\nScreen sharing: "+(if(ShareService.sharing)"ACTIVE" else "Off");restrictions.text=Policy.describe(this)}
 override fun onResume(){super.onResume();handler.post(refresh)}
 override fun onPause(){handler.removeCallbacks(refresh);super.onPause()}
 @Deprecated("Activity result compatibility")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode==100){if(resultCode==RESULT_OK&&data!=null)startVisible(this,Intent(this,ShareService::class.java).putExtra("result",resultCode).putExtra("data",data).putExtra("resolution",resolution).putExtra("quality",quality).putExtra("hardware",hardware));return}
  val result=IntentIntegrator.parseActivityResult(requestCode,resultCode,data)?:return
  val raw=result.contents?:return
  try{
   val qr=SecureLink.parseQr(raw)
   android.app.AlertDialog.Builder(this).setTitle("Pair with parent computer?").setMessage("Address: "+qr.url+"\nThe paired computer can view app usage, enforce configured restrictions and lock this tablet. Screen sharing always requires separate approval.").setNegativeButton("Cancel",null).setPositiveButton("Pair"){_,_->
    Thread{try{SecureLink.pair(this,qr);runOnUiThread{try{startLink();message("Paired")}catch(e:Exception){message(e.message?:"Open app to connect")};update()}}catch(e:Exception){runOnUiThread{message(e.message?:"Pairing failed")}}}.start()
   }.show()
  }catch(e:Exception){message("Invalid pairing QR")}
 }
}