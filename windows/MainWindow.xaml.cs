using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using QRCoder;
namespace FamilyControl;
public partial class MainWindow:Window {
 readonly LinkServer server=new();string page="Dashboard";TextBlock? details;ListBox? list;Image? screen,qr;TextBox? address,minutes,from,to;string? selected;
 static readonly Brush Muted=new SolidColorBrush(Color.FromRgb(151,169,194));
 public MainWindow(){InitializeComponent();foreach(var n in new[]{"Dashboard","Live Screen","Installed Apps","App Restrictions","Device Lock","Screen Time","Schedule","Connection","Activity Logs","Settings"}){var b=new Button{Content=n,HorizontalContentAlignment=HorizontalAlignment.Left};b.Click+=(_,_)=>Show(n);Nav.Children.Add(b);}Show(page);var timer=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(350)};timer.Tick+=(_,_)=>Refresh();timer.Start();Loaded+=async(_,_)=>{var ip=LinkServer.FindAddress();if(ip!="")try{await server.Start(ip);Refresh();}catch(Exception e){MessageBox.Show(e.Message);}};}
 TextBlock Text(string s,int size=15)=>new(){Text=s,FontSize=size,TextWrapping=TextWrapping.Wrap,Margin=new Thickness(0,5,0,8)};
 void Add(UIElement e)=>ContentPanel.Children.Add(e);
 Button ButtonFor(string label,Action click){var b=new Button{Content=label};b.Click+=(_,_)=>Safe(click);return b;}
 void Safe(Action f){try{f();}catch(Exception e){MessageBox.Show(e.Message,"Family Control");}}
 void Cmd(string type,string package="",int mins=0,string f="",string t="",bool blocked=false)=>server.Enqueue(new(Guid.NewGuid().ToString("N"),type,package,mins,f,t,blocked));
 string Package()=> (list?.SelectedItem as AppEntry)?.Package??throw new InvalidOperationException("Select an application.");
 TextBox Input(string initial)=>new(){Text=initial,MinWidth=110};
 void Show(string p){page=p;Heading.Text=p;ContentPanel.Children.Clear();details=null;list=null;screen=null;qr=null;selected=null;
  switch(p){
   case "Dashboard":Add(Text("DEVICE OVERVIEW",13));details=Text("Waiting for device…",20);Add(details);Add(Text("Pair in Settings. Android must be connected to Tailscale."));break;
   case "Live Screen":Add(Text(server.HardwareDecodeAvailable?"H.264 decoder available • JPEG fallback available":"JPEG mode • install FFmpeg and restart Windows to enable H.264"));Add(Text("Start screen sharing on the tablet and approve Android's system dialog. No remote activation."));screen=new Image{Stretch=Stretch.Uniform,MaxHeight=510,Margin=new Thickness(0,12,0,12)};Add(screen);details=Text("Waiting for an approved session");Add(details);Add(ButtonFor("Stop sharing",()=>Cmd("stopShare")));break;
   case "Installed Apps":case "App Restrictions":case "Screen Time":
    Add(Text(p!="Screen Time"?"Launchable apps reported by Android":"Daily foreground-use limit (minutes) and optional blocked time window, tablet local time."));
    list=new ListBox{Height=340,DisplayMemberPath="Label"};list.SelectionChanged+=(_,_)=>{if(list.SelectedItem is AppEntry a){selected=a.Package;if(details!=null)details.Text=a.Package+" • "+(a.Suspended?"Blocked":"Available")+" • "+a.UsedSeconds/60+" min today";}};Add(list);details=Text("Select an application");Add(details);
    if(p=="App Restrictions"){Add(ButtonFor("Block selected",()=>Cmd("manual",Package(),blocked:true)));Add(ButtonFor("Unblock selected",()=>Cmd("manual",Package(),blocked:false)));}
    else if(p=="Screen Time"){Add(Text("Daily limit (0 = disabled)"));minutes=Input("60");Add(minutes);Add(Text("Blocked window (HH:mm, both blank = disabled)"));from=Input("");to=Input("");var row=new StackPanel{Orientation=Orientation.Horizontal};row.Children.Add(from);row.Children.Add(to);Add(row);Add(ButtonFor("Save limit / schedule",()=>{if(!int.TryParse(minutes.Text,out var m)||m<0||m>1440)throw new ArgumentException("Enter 0–1440 minutes.");var f=from.Text.Trim();var t=to.Text.Trim();if((f==""||t=="")&&f!=t||f!=""&&(!TimeOnly.TryParseExact(f,"HH:mm",System.Globalization.CultureInfo.InvariantCulture,System.Globalization.DateTimeStyles.None,out _)||!TimeOnly.TryParseExact(t,"HH:mm",System.Globalization.CultureInfo.InvariantCulture,System.Globalization.DateTimeStyles.None,out _)||f==t))throw new ArgumentException("Enter two different HH:mm values, or leave both blank.");Cmd("rule",Package(),m,f,t);}));Add(ButtonFor("Remove schedule / limit",()=>Cmd("rule",Package())));}
    break;
   case "Device Lock":Add(Text("Lock the tablet immediately using Android's DevicePolicyManager. The normal device PIN remains required to unlock."));Add(ButtonFor("Lock tablet",()=>{if(MessageBox.Show("Lock the paired tablet now?","Confirm",MessageBoxButton.YesNo)==MessageBoxResult.Yes)Cmd("lock");}));break;
   case "Activity Logs":list=new ListBox{Height=490,DisplayMemberPath="Text"};Add(list);break;
   case "Connection":details=Text("Waiting for connection");Add(details);Add(Text("The listener binds only to a private IPv4 address. Use Tailscale or a private routed VPN."));break;
   case "Schedule":Add(Text("Tablet-wide daily restricted window. Eligible third-party apps are restricted; the tablet locks once when the window begins. Core apps and controller remain available."));from=Input("21:00");to=Input("07:00");Add(from);Add(to);Add(ButtonFor("Save tablet schedule",()=>{var f=from.Text.Trim();var t=to.Text.Trim();if(!TimeOnly.TryParseExact(f,"HH:mm",System.Globalization.CultureInfo.InvariantCulture,System.Globalization.DateTimeStyles.None,out _)||!TimeOnly.TryParseExact(t,"HH:mm",System.Globalization.CultureInfo.InvariantCulture,System.Globalization.DateTimeStyles.None,out _)||f==t)throw new ArgumentException("Enter different HH:mm times.");Cmd("deviceSchedule",f:f,t:t);}));Add(ButtonFor("Clear tablet schedule",()=>Cmd("deviceSchedule")));break;
   case "Settings":
    Add(Text("Private Tailscale / VPN / LAN IPv4 address"));address=Input(server.Address??LinkServer.FindAddress());Add(address);
    var start=new Button{Content="Start secure listener"};start.Click+=async(_,_)=>{try{await server.Start(address.Text.Trim());Refresh();}catch(Exception e){MessageBox.Show(e.Message);}};Add(start);
    Add(ButtonFor("Create QR pairing code (5 minutes)",()=>{using var gen=new QRCodeGenerator();using var data=gen.CreateQrCode(server.NewPair(),QRCodeGenerator.ECCLevel.M);using var png=new PngByteQRCode(data);qr!.Source=Bitmap(png.GetGraphic(6));}));
    qr=new Image{Width=260,Height=260,HorizontalAlignment=HorizontalAlignment.Left,Margin=new Thickness(0,12,0,12)};Add(qr);
    Add(ButtonFor("Revoke pairing",()=>{if(MessageBox.Show("Revoke the paired tablet?","Confirm",MessageBoxButton.YesNo)==MessageBoxResult.Yes){server.Revoke();qr.Source=null;}}));Add(Text("Use the same tailnet and restrict TCP 47831 to the two devices. Do not forward this port publicly."));break;
  }Refresh();
 }
 static BitmapImage Bitmap(byte[] data){using var ms=new MemoryStream(data);var b=new BitmapImage();b.BeginInit();b.CacheOption=BitmapCacheOption.OnLoad;b.StreamSource=ms;b.EndInit();b.Freeze();return b;}
 void Refresh(){var(s,on,frame,logs)=server.Snapshot();Connection.Text=on?"● Connected":server.Paired?"○ Offline":"○ Not paired";
  if(page=="Dashboard"&&details!=null)details.Text=s==null?"No device connected":s.Name+"\nAndroid: "+s.Android+" (API "+s.Api+")\nApp restriction method: "+s.RestrictionMode+"\nBattery: "+s.Battery+"%\nDevice Owner: "+(s.Owner?"Enabled":"Not enabled")+"\nDevice Admin: "+(s.Admin?"Enabled":"Not enabled")+"\nUsage access: "+(s.Usage?"Enabled":"Not enabled")+"\nScreen sharing: "+(s.Sharing&&on?"Active":"Off")+"\nVisible apps: "+s.Apps.Count;
  if(page=="Connection"&&details!=null)details.Text=(on?"Connected":"Offline")+"\nListener: "+(server.Address??"Not started")+"\nAndroid: "+(s?.Android??"Unknown")+"\nAuthenticated TLS pairing: "+server.Paired;
  if(page=="Live Screen"&&screen!=null){try{screen.Source=frame==null?null:Bitmap(frame);}catch{screen.Source=null;}if(details!=null)details.Text=frame!=null?"Live • approved by tablet":"No active frames";}
  if((page=="Installed Apps"||page=="App Restrictions"||page=="Screen Time")&&list!=null){var apps=s?.Apps??new();var old=list.ItemsSource as IEnumerable<AppEntry>;if(old==null||!old.SequenceEqual(apps)){var key=selected;list.ItemsSource=apps;list.SelectedItem=apps.FirstOrDefault(a=>a.Package==key);}}
  if(page=="Activity Logs"&&list!=null&&list.Items.Count!=logs.Length)list.ItemsSource=logs.Reverse().Select(x=>new LogEntry(x.Time,x.Time.ToString("HH:mm:ss")+"  "+x.Text)).ToArray();
 }
}