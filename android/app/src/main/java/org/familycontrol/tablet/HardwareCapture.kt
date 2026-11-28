package org.familycontrol.tablet

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.nio.ByteBuffer
import java.util.UUID

// Screen encoder is created only inside a locally approved MediaProjection session.
class HardwareCapture(private val context:Context,width:Int,height:Int,quality:Int):AutoCloseable {
 private val codec:MediaCodec
 val surface:Surface
 private val stream=UUID.randomUUID().toString()
 private var config=ByteArray(0)
 private var failures=0
 private val info=MediaCodec.BufferInfo()
 init {
  val format=MediaFormat.createVideoFormat("video/avc",width,height)
  format.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
  format.setInteger(MediaFormat.KEY_BIT_RATE,(width.toLong()*height*quality/12).coerceIn(350_000,8_000_000).toInt())
  format.setInteger(MediaFormat.KEY_FRAME_RATE,12)
  format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
  val candidates=MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter{
   it.isEncoder&&it.supportedTypes.any{type->type.equals("video/avc",true)}&&
   (if(Build.VERSION.SDK_INT>=29)it.isHardwareAccelerated else !it.name.lowercase().let{n->n.startsWith("omx.google")||n.startsWith("c2.android")||n.contains("software")||n.contains(".sw.")})
  }
  val chosen=candidates.firstOrNull{try{it.getCapabilitiesForType("video/avc").isFormatSupported(format)}catch(_:Exception){false}}?:error("No compatible hardware AVC encoder")
  codec=MediaCodec.createByCodecName(chosen.name)
  try{codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);surface=codec.createInputSurface();codec.start()}catch(e:Exception){codec.release();throw e}
 }
 private fun copy(b:ByteBuffer):ByteArray{val d=b.duplicate();return ByteArray(d.remaining()).also{d.get(it)}}
 private fun annexB(bytes:ByteArray):ByteArray{
  if(bytes.size<4)return bytes
  if(bytes[0]==0.toByte()&&bytes[1]==0.toByte()&&(bytes[2]==1.toByte()||(bytes[2]==0.toByte()&&bytes[3]==1.toByte())))return bytes
  val out=java.io.ByteArrayOutputStream();var p=0
  while(p+4<=bytes.size){
   val n=((bytes[p].toInt() and 255) shl 24) or ((bytes[p+1].toInt() and 255) shl 16) or ((bytes[p+2].toInt() and 255) shl 8) or (bytes[p+3].toInt() and 255)
   p+=4;if(n<=0||n>bytes.size-p)return byteArrayOf(0,0,0,1)+bytes
   out.write(byteArrayOf(0,0,0,1));out.write(bytes,p,n);p+=n
  }
  return if(p==bytes.size)out.toByteArray() else byteArrayOf(0,0,0,1)+bytes
 }
 fun drain(){
  repeat(4){
   val index=codec.dequeueOutputBuffer(info,0)
   if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
    val f=codec.outputFormat
    config=listOf("csd-0","csd-1").mapNotNull{f.getByteBuffer(it)?.let{b->annexB(copy(b))}}.fold(ByteArray(0)){a,b->a+b}
    return@repeat
   }
   if(index<0)return
   val flags=info.flags
   var packet=ByteArray(0)
   try{val b=codec.getOutputBuffer(index);if(b!=null&&info.size>0){b.position(info.offset);b.limit(info.offset+info.size);packet=annexB(copy(b))}}finally{codec.releaseOutputBuffer(index,false)}
   if(packet.isEmpty())return@repeat
   if(flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG!=0){config=packet;return@repeat}
   if(flags and MediaCodec.BUFFER_FLAG_KEY_FRAME!=0&&config.isNotEmpty())packet=config+packet
   val pairing=SecureLink.load(context)?:throw Revoked()
   try{SecureLink.post(pairing,"/video",packet,content="application/octet-stream",streamId=stream);failures=0}catch(e:Revoked){throw e}catch(e:Exception){if(++failures>=15)throw e}
  }
 }
 override fun close(){try{codec.stop()}catch(_:Exception){};try{surface.release()}catch(_:Exception){};try{codec.release()}catch(_:Exception){}}
}