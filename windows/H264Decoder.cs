using System.Diagnostics;
using System.IO;
using System.Threading.Channels;
namespace FamilyControl;
public sealed class H264Decoder:IDisposable{
 public static string? Executable(){
  var local=Path.Combine(AppContext.BaseDirectory,"ffmpeg.exe");if(File.Exists(local))return local;
  foreach(var dir in (Environment.GetEnvironmentVariable("PATH")??"").Split(Path.PathSeparator,StringSplitOptions.RemoveEmptyEntries))try{if(Path.IsPathFullyQualified(dir)){var p=Path.Combine(dir,"ffmpeg.exe");if(File.Exists(p))return p;}}catch{}
  return null;
 }
 readonly Process process;
 readonly CancellationTokenSource cancel=new();
 readonly Channel<byte[]> queue=Channel.CreateBounded<byte[]>(new BoundedChannelOptions(24){FullMode=BoundedChannelFullMode.Wait,SingleReader=true});
 public bool Alive{get{try{return !process.HasExited&&!cancel.IsCancellationRequested;}catch{return false;}}}
 public H264Decoder(string exe,Action<byte[]> onFrame){
  var info=new ProcessStartInfo(exe){UseShellExecute=false,CreateNoWindow=true,RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true};
  foreach(var a in new[]{"-hide_banner","-loglevel","error","-probesize","32768","-analyzeduration","0","-flags","low_delay","-threads","2","-f","h264","-i","pipe:0","-an","-f","image2pipe","-vcodec","mjpeg","-q:v","5","pipe:1"})info.ArgumentList.Add(a);
  process=Process.Start(info)??throw new IOException("Could not start FFmpeg");
  _=Task.Run(async()=>{try{await foreach(var p in queue.Reader.ReadAllAsync(cancel.Token)){await process.StandardInput.BaseStream.WriteAsync(p,cancel.Token);await process.StandardInput.BaseStream.FlushAsync(cancel.Token);}}catch{}});
  _=Task.Run(async()=>{try{await process.StandardError.ReadToEndAsync(cancel.Token);}catch{}});
  _=Task.Run(async()=>{
   try{var data=new byte[32768];using var image=new MemoryStream();int previous=-1;bool open=false;
    while(!cancel.IsCancellationRequested){
     var n=await process.StandardOutput.BaseStream.ReadAsync(data,cancel.Token);if(n==0)break;
     for(int j=0;j<n;j++){int b=data[j];
      if(!open){if(previous==255&&b==216){image.SetLength(0);image.WriteByte(255);image.WriteByte(216);open=true;}}
      else {image.WriteByte((byte)b);if(previous==255&&b==217){onFrame(image.ToArray());open=false;}else if(image.Length>4_000_000){open=false;image.SetLength(0);}}
      previous=b;
     }
    }
   }catch{}
  });
 }
 public bool Push(byte[] bytes)=>Alive&&queue.Writer.TryWrite(bytes);
 public void Dispose(){try{cancel.Cancel();queue.Writer.TryComplete();if(!process.HasExited)process.Kill(true);process.Dispose();}catch{}}
}