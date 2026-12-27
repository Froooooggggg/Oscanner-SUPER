using System;
using System.Drawing;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Windows.Forms;

class Launcher : ApplicationContext {
    readonly NotifyIcon tray = new NotifyIcon();
    readonly string home = AppDomain.CurrentDomain.BaseDirectory;
    bool busy, online;
    const string panel = "http://127.0.0.1:17861/";
    [STAThread] static void Main() {
        bool first;
        using (var mutex = new Mutex(true, @"Local\OscannerPC", out first)) {
            if (!first) { Process.Start(panel); return; }
            Application.EnableVisualStyles();
            Application.Run(new Launcher());
        }
    }
    Launcher() {
        var menu = new ContextMenuStrip();
        menu.Items.Add("打开控制台", null, (s,e) => { if(online) Process.Start(panel); else Run(true); });
        menu.Items.Add("打开日志目录", null, (s,e) => Process.Start(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Oscanner-PC")));
        menu.Items.Add("停止服务并退出", null, (s,e) => { if(online) Run(false); else if(!busy) ExitThread(); });
        tray.ContextMenuStrip = menu;
        tray.Icon = SystemIcons.Application;
        tray.Visible = true;
        tray.DoubleClick += (s,e) => { if(online) Process.Start(panel); else Run(true); };
        Application.ApplicationExit += (s,e) => tray.Dispose();
        Application.Idle += Begin;
    }
    void Begin(object s,EventArgs e) { Application.Idle -= Begin; Run(true); }
    async void Run(bool start) {
        if (busy) return;
        busy = true;
        tray.Text = start ? "OscannerSUPER · 正在加载模型" : "OscannerSUPER · 正在停止";
        try {
            var info = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,@"WindowsPowerShell\v1.0\powershell.exe"),
                "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + Path.Combine(home,@"app\pc\desktop.ps1") + "\" " + (start?"start":"stop"));
            info.WorkingDirectory = home;
            info.UseShellExecute = false;
            info.CreateNoWindow = true;
            using(var p=Process.Start(info)) {
                await System.Threading.Tasks.Task.Run(() => p.WaitForExit());
                if(p.ExitCode!=0) throw new Exception(start?"启动失败，请检查网络、端口和日志目录。":"停止失败，请等待识别完成再试。");
            }
            online = start;
            if (start) Process.Start(panel);
            else ExitThread();
        } catch(Exception ex) { MessageBox.Show(ex.Message,"OscannerSUPER"); }
        finally { busy=false; tray.Text=online?"OscannerSUPER · 服务运行中":"OscannerSUPER · 双击重试"; }
    }
}
