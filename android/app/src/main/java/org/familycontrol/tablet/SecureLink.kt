package org.familycontrol.tablet

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import java.security.KeyPairGenerator
import java.math.BigInteger
import java.util.Calendar
import javax.security.auth.x500.X500Principal
import javax.crypto.spec.SecretKeySpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class Pairing(val url:String,val pin:String,val token:String)
class Revoked:Exception("Pairing was revoked")
object SecureLink {
 private const val alias="FamilyControlPairingV1"
 private fun key(c:Context):SecretKey {
  if(Build.VERSION.SDK_INT<23)return legacyKey(c)
  val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  (store.getKey(alias,null) as? SecretKey)?.let{return it}
  return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
  }.generateKey()
 }
 @Suppress("DEPRECATION")
 private fun legacyKey(c:Context):SecretKey{
  val name=alias+"RSA";val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  if(!store.containsAlias(name)){
   val start=Calendar.getInstance();val end=Calendar.getInstance().apply{add(Calendar.YEAR,10)}
   KeyPairGenerator.getInstance("RSA","AndroidKeyStore").apply{initialize(KeyPairGeneratorSpec.Builder(c).setAlias(name).setSubject(X500Principal("CN=Family Control Legacy")).setSerialNumber(BigInteger.ONE).setStartDate(start.time).setEndDate(end.time).build())}.generateKeyPair()
  }
  val prefs=c.getSharedPreferences("secure",0);val wrapped=prefs.getString("wrappedKey",null)
  val cipher=Cipher.getInstance("RSA/ECB/PKCS1Padding")
  if(wrapped!=null){cipher.init(Cipher.DECRYPT_MODE,store.getKey(name,null));return SecretKeySpec(cipher.doFinal(Base64.decode(wrapped,Base64.NO_WRAP)),"AES")}
  val raw=ByteArray(32).also{java.security.SecureRandom().nextBytes(it)}
  cipher.init(Cipher.ENCRYPT_MODE,store.getCertificate(name).publicKey)
  check(prefs.edit().putString("wrappedKey",Base64.encodeToString(cipher.doFinal(raw),Base64.NO_WRAP)).commit())
  return SecretKeySpec(raw,"AES")
 }
 @Synchronized fun save(c:Context,p:Pairing){
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");if(Build.VERSION.SDK_INT<23){val iv=ByteArray(12).also{java.security.SecureRandom().nextBytes(it)};cipher.init(Cipher.ENCRYPT_MODE,key(c),GCMParameterSpec(128,iv))}else cipher.init(Cipher.ENCRYPT_MODE,key(c))
  val bytes=JSONObject().put("url",p.url).put("pin",p.pin).put("token",p.token).toString().toByteArray()
  val encoded=Base64.encodeToString(cipher.iv+cipher.doFinal(bytes),Base64.NO_WRAP)
  check(c.getSharedPreferences("secure",0).edit().putString("pair",encoded).commit())
 }
 @Synchronized fun load(c:Context):Pairing?=try{
  val raw=c.getSharedPreferences("secure",0).getString("pair",null)
  if(raw==null)null else {
   val b=Base64.decode(raw,Base64.NO_WRAP);val cipher=Cipher.getInstance("AES/GCM/NoPadding")
   cipher.init(Cipher.DECRYPT_MODE,key(c),GCMParameterSpec(128,b.copyOfRange(0,12)))
   val j=JSONObject(String(cipher.doFinal(b.copyOfRange(12,b.size)),Charsets.UTF_8))
   Pairing(j.getString("url"),j.getString("pin"),j.getString("token"))
  }
 }catch(_:Exception){null}
 @Synchronized fun clear(c:Context){c.getSharedPreferences("secure",0).edit().remove("pair").commit()}
 private fun hex(b:ByteArray)=b.joinToString(""){ "%02X".format(it.toInt() and 255) }
 fun validate(p:Pairing){
  val u=URL(p.url);val nums=u.host.split(".").map{it.toIntOrNull()?:-1}
  require(u.protocol=="https"&&u.port==47831&&u.path.isEmpty()&&u.userInfo==null&&u.query==null&&u.ref==null)
  require(nums.size==4&&nums.all{it in 0..255}&&((nums[0]==100&&nums[1] in 64..127)||nums[0]==10||(nums[0]==172&&nums[1] in 16..31)||(nums[0]==192&&nums[1]==168)))
  require(p.pin.matches(Regex("[A-Fa-f0-9]{64}")))
 }
 fun parseQr(raw:String):Pairing {
  val j=JSONObject(raw);val p=Pairing(j.getString("url"),j.getString("pin"),j.getString("code"))
  validate(p);require(p.token.matches(Regex("[A-Fa-f0-9]{64}")));return p
 }
 fun pair(c:Context,qr:Pairing):Pairing {
  val result=JSONObject(String(post(qr,"/pair",JSONObject().put("code",qr.token).toString().toByteArray(),false),Charsets.UTF_8))
  val token=result.getString("token");require(token.matches(Regex("[A-Fa-f0-9]{64}")))
  return qr.copy(token=token).also{save(c,it)}
 }
 fun post(p:Pairing,path:String,body:ByteArray,auth:Boolean=true,content:String="application/json",streamId:String?=null):ByteArray {
  validate(p);require(path in listOf("/pair","/poll","/frame","/video"))
  val host=URL(p.url).host
  val trust=object:X509TrustManager{
   override fun getAcceptedIssuers():Array<X509Certificate> = emptyArray()
   override fun checkClientTrusted(chain:Array<out X509Certificate>,authType:String){throw java.security.cert.CertificateException("Client certificates not used")}
   override fun checkServerTrusted(chain:Array<out X509Certificate>,authType:String){
    if(chain.isEmpty())throw java.security.cert.CertificateException("Empty certificate chain")
    chain[0].checkValidity()
    val actual=hex(MessageDigest.getInstance("SHA-256").digest(chain[0].encoded))
    if(!MessageDigest.isEqual(actual.toByteArray(),p.pin.uppercase(java.util.Locale.ROOT).toByteArray()))throw java.security.cert.CertificateException("Certificate pin mismatch")
   }
  }
  val tls=SSLContext.getInstance("TLS").apply{init(null,arrayOf(trust),null)}
  val conn=URL(p.url+path).openConnection() as HttpsURLConnection
  try{
   conn.sslSocketFactory=tls.socketFactory
   conn.hostnameVerifier=javax.net.ssl.HostnameVerifier{h,session->h==host&&try{val cert=session.peerCertificates[0] as X509Certificate;hex(MessageDigest.getInstance("SHA-256").digest(cert.encoded)).equals(p.pin,true)}catch(_:Exception){false}}
   conn.instanceFollowRedirects=false;conn.connectTimeout=6000;conn.readTimeout=6000;conn.requestMethod="POST";conn.doOutput=true
   conn.setRequestProperty("Content-Type",content)
   if(streamId!=null)conn.setRequestProperty("X-Stream-Id",streamId)
   if(auth)conn.setRequestProperty("Authorization","Bearer "+p.token)
   conn.setFixedLengthStreamingMode(body.size);conn.outputStream.use{it.write(body)}
   val status=conn.responseCode
   if(status==401&&auth)throw Revoked()
   if(status !in 200..299)throw java.io.IOException("HTTP "+status)
   return conn.inputStream.use{it.readBytes()}
  }finally{conn.disconnect()}
 }
}