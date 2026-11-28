using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Hosting;
using Microsoft.Extensions.Hosting;

namespace FamilyControl;
public record AppEntry(string Package,string Label,bool Suspended,long UsedSeconds);
public record DeviceStatus(string Name,int Battery,bool Owner,bool Admin,bool Usage,bool Sharing,List<AppEntry> Apps,int Api=0,string Android="",string RestrictionMode="");
public record Command(string Id,string Type,string Package="",int Minutes=0,string From="",string To="",bool Blocked=false);
public record Ack(string Id,bool Ok,string Message);
public record Poll(DeviceStatus Status,Ack? Ack);
public record PairData(string Code);
public record LogEntry(DateTime Time,string Text);
public sealed class LinkServer {
 public static readonly string Folder=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"FamilyControlLegacy");
 static readonly JsonSerializerOptions Json=new(JsonSerializerDefaults.Web);
 readonly object gate=new();
 readonly string secretFile=Path.Combine(Folder,"device.bin"), certFile=Path.Combine(Folder,"tls.bin"), logFile=Path.Combine(Folder,"activity.jsonl");
 string? token, code; DateTime codeExpiry; readonly List<Command> pending=new(); readonly List<LogEntry> logs=new();
 DeviceStatus? status; DateTime seen; byte[]? frame; DateTime frameTime;
 WebApplication? web; X509Certificate2? cert; H264Decoder? decoder; string? streamId;
 readonly string? ffmpeg=H264Decoder.Executable(); public bool HardwareDecodeAvailable=>ffmpeg!=null;
 void StopDecoder(){var d=decoder;decoder=null;streamId=null;d?.Dispose();}
 public string? Address {get;private set;} public bool Paired {get{lock(gate)return token!=null;}}
 public LinkServer(){Directory.CreateDirectory(Folder);try{if(File.Exists(secretFile))token=Encoding.UTF8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(secretFile),null,DataProtectionScope.CurrentUser));}catch{token=null;}try{foreach(var l in File.ReadLines(logFile).TakeLast(500)){var e=JsonSerializer.Deserialize<LogEntry>(l,Json);if(e!=null)logs.Add(e);}}catch{}}
 public static bool IsTail(IPAddress ip){var b=ip.GetAddressBytes();return b.Length==4&&b[0]==100&&b[1]>=64&&b[1]<=127;}
 public static bool IsPrivate(IPAddress ip){var b=ip.GetAddressBytes();return IsTail(ip)||b.Length==4&&(b[0]==10||b[0]==172&&b[1]>=16&&b[1]<=31||b[0]==192&&b[1]==168);}
 public static string FindAddress()=>NetworkInterface.GetAllNetworkInterfaces().Where(n=>n.Name.Contains("Tailscale",StringComparison.OrdinalIgnoreCase)||n.Description.Contains("Tailscale",StringComparison.OrdinalIgnoreCase)).SelectMany(n=>n.GetIPProperties().UnicastAddresses).Select(a=>a.Address).FirstOrDefault(IsTail)?.ToString()??"";
 static string Secret()=>Convert.ToHexString(RandomNumberGenerator.GetBytes(32));
 static bool Equal(string? a,string? b)=>a!=null&&b!=null&&CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(a),Encoding.UTF8.GetBytes(b));
 void SaveToken(){if(token==null){File.Delete(secretFile);return;}File.WriteAllBytes(secretFile,ProtectedData.Protect(Encoding.UTF8.GetBytes(token),null,DataProtectionScope.CurrentUser));}
 X509Certificate2 LoadCertificate(){
  if(File.Exists(certFile))return new X509Certificate2(ProtectedData.Unprotect(File.ReadAllBytes(certFile),null,DataProtectionScope.CurrentUser),(string?)null,X509KeyStorageFlags.EphemeralKeySet|X509KeyStorageFlags.Exportable);
  using var rsa=RSA.Create(3072);var req=new CertificateRequest("CN=FamilyControl",rsa,HashAlgorithmName.SHA256,RSASignaturePadding.Pkcs1);
  req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false,false,0,true));
  req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature|X509KeyUsageFlags.KeyEncipherment,true));
  var usages=new OidCollection{new Oid("1.3.6.1.5.5.7.3.1")};req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(usages,false));
  using var created=req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1),DateTimeOffset.UtcNow.AddYears(5));
  var pfx=created.Export(X509ContentType.Pfx);File.WriteAllBytes(certFile,ProtectedData.Protect(pfx,null,DataProtectionScope.CurrentUser));
  return new X509Certificate2(pfx,(string?)null,X509KeyStorageFlags.EphemeralKeySet|X509KeyStorageFlags.Exportable);
 }
 public async Task Start(string address){
  if(web!=null)return;
  if(!IPAddress.TryParse(address,out var ip)||!IsPrivate(ip))throw new ArgumentException("Use a Tailscale or private VPN/LAN IPv4 address.");
  cert=LoadCertificate();
  var builder=WebApplication.CreateSlimBuilder();
  builder.WebHost.ConfigureKestrel(k=>{k.Limits.MaxRequestBodySize=4_000_000;k.Listen(ip,47831,o=>o.UseHttps(cert));});
  var server=builder.Build();
  server.MapPost("/pair",(PairData input)=>{lock(gate){
   if(token!=null||DateTime.UtcNow>codeExpiry||!Equal(code,input.Code))return Results.Unauthorized();
   token=Secret();SaveToken();code=null;AddLog("Device paired");return Results.Json(new{token},Json);
  }});
  server.MapPost("/poll",(HttpContext ctx,Poll input)=>{lock(gate){
   if(!Authorized(ctx))return Results.Unauthorized();
   status=input.Status;seen=DateTime.UtcNow;if(!status.Sharing){frame=null;StopDecoder();}
   if(input.Ack!=null){var c=pending.FirstOrDefault(x=>x.Id==input.Ack.Id);if(c!=null){pending.Remove(c);AddLog(c.Type+" "+c.Package+": "+(input.Ack.Ok?"OK ":"FAILED ")+input.Ack.Message);}}
   return Results.Json(new{command=pending.FirstOrDefault(),h264=HardwareDecodeAvailable},Json);
  }});
  server.MapPost("/frame",async (HttpContext ctx)=>{
   lock(gate){if(!Authorized(ctx))return Results.Unauthorized();if(status?.Sharing!=true)return Results.StatusCode(409);}
   using var ms=new MemoryStream();await ctx.Request.Body.CopyToAsync(ms,ctx.RequestAborted);
   if(ms.Length<4||ms.Length>3_500_000)return Results.BadRequest();
   var bytes=ms.ToArray();if(bytes[0]!=255||bytes[1]!=216)return Results.BadRequest();
   lock(gate){if(!Authorized(ctx))return Results.Unauthorized();if(status?.Sharing!=true)return Results.StatusCode(409);StopDecoder();frame=bytes;frameTime=DateTime.UtcNow;}
   return Results.Ok();
  });
  server.MapPost("/video",async (HttpContext ctx)=>{
   lock(gate){if(!Authorized(ctx))return Results.Unauthorized();if(status?.Sharing!=true)return Results.StatusCode(409);if(ffmpeg==null)return Results.StatusCode(415);}
   var id=ctx.Request.Headers["X-Stream-Id"].ToString();if(!Guid.TryParse(id,out _))return Results.BadRequest();
   using var ms=new MemoryStream();await ctx.Request.Body.CopyToAsync(ms,ctx.RequestAborted);if(ms.Length<4||ms.Length>3_500_000)return Results.BadRequest();
   var bytes=ms.ToArray();
   lock(gate){if(!Authorized(ctx))return Results.Unauthorized();if(status?.Sharing!=true)return Results.StatusCode(409);
    try{
     if(streamId!=id||decoder?.Alive!=true){StopDecoder();streamId=id;decoder=new H264Decoder(ffmpeg!,jpg=>{lock(gate){if(streamId==id&&status?.Sharing==true&&token!=null){frame=jpg;frameTime=DateTime.UtcNow;}}});}
     return decoder.Push(bytes)?Results.Ok():Results.StatusCode(503);
    }catch{StopDecoder();return Results.StatusCode(503);}
   }
  });
  await server.StartAsync();web=server;Address=address;AddLog("Listening on Tailscale");
 }
 bool Authorized(HttpContext ctx)=>Equal("Bearer "+token,ctx.Request.Headers.Authorization.ToString())&&token!=null;
 public string NewPair(){lock(gate){if(cert==null||Address==null)throw new InvalidOperationException("Start the listener first.");if(token!=null)throw new InvalidOperationException("Revoke current pairing first.");code=Secret();codeExpiry=DateTime.UtcNow.AddMinutes(5);return JsonSerializer.Serialize(new{url="https://"+Address+":47831",pin=Convert.ToHexString(SHA256.HashData(cert.RawData)),code},Json);}}
 public void Revoke(){lock(gate){token=null;code=null;pending.Clear();status=null;frame=null;StopDecoder();seen=default;SaveToken();AddLog("Pairing revoked");}}
 public void Enqueue(Command command){lock(gate){if(token==null||DateTime.UtcNow-seen>TimeSpan.FromSeconds(20))throw new InvalidOperationException("Tablet is offline.");if(pending.Count>=30)throw new InvalidOperationException("Command queue full.");pending.Add(command);AddLog("Queued: "+command.Type+" "+command.Package);}}
 public (DeviceStatus? Status,bool Online,byte[]? Frame,LogEntry[] Logs) Snapshot(){lock(gate){bool online=DateTime.UtcNow-seen<TimeSpan.FromSeconds(20);if(!online)StopDecoder();return(status,online,online&&DateTime.UtcNow-frameTime<TimeSpan.FromSeconds(6)?frame:null,logs.ToArray());}}
 void AddLog(string message){lock(gate){var entry=new LogEntry(DateTime.Now,message);logs.Add(entry);if(logs.Count>500)logs.RemoveAt(0);try{File.AppendAllText(logFile,JsonSerializer.Serialize(entry,Json)+"\n");}catch{}}}
}