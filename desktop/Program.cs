using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;
using Microsoft.Win32;

namespace NetShare
{
    static class Program
    {
        [STAThread]
        static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new MainForm());
        }
    }

    class MainForm : Form
    {
        const string RegKey = @"Software\Microsoft\Windows\CurrentVersion\Internet Settings";

        [DllImport("wininet.dll")]
        static extern bool InternetSetOption(IntPtr h, int opt, IntPtr buf, int len);

        RadioButton usb, wifi;
        TextBox ip;
        NumericUpDown port;
        CheckBox sysProxy;
        Button toggle, browser;
        Label status;

        bool connected, proxySet, usedAdb;
        string target, adbPath, oldServer;
        int oldEnable, connPort;

        static Label L(string t, int x, int y) { return new Label { Text = t, Left = x, Top = y, AutoSize = true }; }

        public MainForm()
        {
            Text = "NetShare";
            ClientSize = new Size(372, 290);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            Font = new Font("Segoe UI", 9.5f);

            usb = new RadioButton { Text = "USB (recomendado)", Left = 16, Top = 40, AutoSize = true, Checked = true };
            wifi = new RadioButton { Text = "WiFi / red local", Left = 16, Top = 66, AutoSize = true };
            ip = new TextBox { Left = 150, Top = 94, Width = 150, Enabled = false };
            port = new NumericUpDown { Left = 150, Top = 124, Width = 80, Minimum = 1, Maximum = 65535, Value = 1080 };
            sysProxy = new CheckBox { Text = "Configurar el proxy de Windows", Left = 16, Top = 156, AutoSize = true, Checked = true };
            toggle = new Button { Text = "Conectar", Left = 16, Top = 190, Width = 160, Height = 38 };
            browser = new Button { Text = "Abrir Edge con proxy", Left = 190, Top = 190, Width = 166, Height = 38, Enabled = false };
            status = new Label { Left = 16, Top = 244, Width = 340, Height = 40, AutoSize = false };

            Controls.AddRange(new Control[] {
                L("Modo de conexión:", 16, 14), usb, wifi,
                L("IP del teléfono:", 36, 98), ip, L("Puerto:", 36, 128), port,
                sysProxy, toggle, browser, status });

            wifi.CheckedChanged += (s, e) => ip.Enabled = wifi.Checked;
            toggle.Click += (s, e) => { if (connected) Disconnect(); else Connect(); };
            browser.Click += (s, e) => OpenBrowser();
            FormClosing += (s, e) => { if (connected) Disconnect(); };
            SetState(false);
        }

        void SetState(bool c)
        {
            connected = c;
            toggle.Text = c ? "Desconectar" : "Conectar";
            usb.Enabled = wifi.Enabled = port.Enabled = sysProxy.Enabled = !c;
            ip.Enabled = !c && wifi.Checked;
            browser.Enabled = c;
            status.ForeColor = c ? Color.SeaGreen : Color.Gray;
            status.Text = c ? "Conectado a " + target : "Desconectado";
        }

        static void Warn(string m) { MessageBox.Show(m, "NetShare", MessageBoxButtons.OK, MessageBoxIcon.Warning); }

        void Connect()
        {
            int p = (int)port.Value;
            try
            {
                Cursor = Cursors.WaitCursor;
                usedAdb = false;
                if (usb.Checked)
                {
                    adbPath = FindAdb();
                    if (adbPath == null) return;
                    string devs = Run(adbPath, "devices");
                    if (!devs.Contains("\tdevice"))
                    {
                        Warn("No se detecta el teléfono.\n\nConéctalo por USB, activa la depuración USB y acepta el aviso que aparece en el teléfono.");
                        return;
                    }
                    string f = Run(adbPath, "forward tcp:" + p + " tcp:" + p);
                    if (f.ToLower().Contains("error")) { Warn("adb no pudo abrir el puerto " + p + ":\n" + f); return; }
                    usedAdb = true;
                    target = "127.0.0.1:" + p;
                }
                else
                {
                    if (string.IsNullOrWhiteSpace(ip.Text)) { Warn("Escribe la IP que muestra la app en el teléfono."); return; }
                    target = ip.Text.Trim() + ":" + p;
                }

                string host = target.Substring(0, target.LastIndexOf(':'));
                if (!CheckSocks(host, p))
                {
                    if (usedAdb) Run(adbPath, "forward --remove tcp:" + p);
                    Warn("El teléfono no responde.\n\nAbre NetShare en el teléfono, toca Iniciar y usa el mismo modo (USB o WiFi) en ambos lados.");
                    return;
                }

                connPort = p;
                if (sysProxy.Checked) { SetProxy(true); proxySet = true; }
                SetState(true);
            }
            catch (Exception e) { Warn("Error: " + e.Message); }
            finally { Cursor = Cursors.Default; }
        }

        void Disconnect()
        {
            try
            {
                if (proxySet) { SetProxy(false); proxySet = false; }
                if (usedAdb && adbPath != null) Run(adbPath, "forward --remove tcp:" + connPort);
            }
            catch { }
            SetState(false);
        }

        void SetProxy(bool on)
        {
            using (var k = Registry.CurrentUser.OpenSubKey(RegKey, true))
            {
                if (on)
                {
                    oldEnable = Convert.ToInt32(k.GetValue("ProxyEnable", 0));
                    oldServer = k.GetValue("ProxyServer") as string;
                    k.SetValue("ProxyServer", "socks=" + target);
                    k.SetValue("ProxyEnable", 1, RegistryValueKind.DWord);
                }
                else
                {
                    k.SetValue("ProxyEnable", oldEnable, RegistryValueKind.DWord);
                    if (oldServer != null) k.SetValue("ProxyServer", oldServer);
                    else k.DeleteValue("ProxyServer", false);
                }
            }
            InternetSetOption(IntPtr.Zero, 39, IntPtr.Zero, 0); // settings changed
            InternetSetOption(IntPtr.Zero, 37, IntPtr.Zero, 0); // refresh
        }

        // Comprueba que el teléfono responde como servidor SOCKS5.
        static bool CheckSocks(string host, int p)
        {
            try
            {
                using (var c = new TcpClient())
                {
                    var r = c.BeginConnect(host, p, null, null);
                    if (!r.AsyncWaitHandle.WaitOne(3000)) return false;
                    c.EndConnect(r);
                    var s = c.GetStream();
                    s.ReadTimeout = 3000;
                    s.Write(new byte[] { 5, 1, 0 }, 0, 3);
                    var b = new byte[2];
                    return s.Read(b, 0, 2) == 2 && b[0] == 5;
                }
            }
            catch { return false; }
        }

        void OpenBrowser()
        {
            try
            {
                string prof = Path.Combine(Path.GetTempPath(), "netshare-profile");
                Process.Start(new ProcessStartInfo
                {
                    FileName = "msedge",
                    Arguments = "--proxy-server=\"socks5://" + target + "\" --user-data-dir=\"" + prof + "\"",
                    UseShellExecute = true
                });
            }
            catch (Exception e) { Warn("No se pudo abrir Edge: " + e.Message); }
        }

        string FindAdb()
        {
            string baseDir = AppDomain.CurrentDomain.BaseDirectory;
            string appData = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NetShare", "platform-tools", "adb.exe");
            foreach (var c in new[] { Path.Combine(baseDir, "platform-tools", "adb.exe"), appData, @"C:\platform-tools\adb.exe" })
                if (File.Exists(c)) return c;
            foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(';'))
            {
                try { var f = Path.Combine(dir.Trim(), "adb.exe"); if (File.Exists(f)) return f; } catch { }
            }
            if (MessageBox.Show("No se encontró adb, la herramienta de Google necesaria para el modo USB.\n\n¿Descargarla ahora desde dl.google.com (unos 10 MB)?",
                "NetShare", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return null;
            return DownloadAdb(appData);
        }

        string DownloadAdb(string adbExe)
        {
            try
            {
                status.Text = "Descargando adb...";
                status.Refresh();
                ServicePointManager.SecurityProtocol |= (SecurityProtocolType)3072; // TLS 1.2
                string dir = Path.GetDirectoryName(adbExe);
                string root = Path.GetDirectoryName(dir);
                Directory.CreateDirectory(root);
                if (Directory.Exists(dir)) Directory.Delete(dir, true);
                string zip = Path.Combine(Path.GetTempPath(), "platform-tools.zip");
                using (var w = new WebClient())
                    w.DownloadFile("https://dl.google.com/android/repository/platform-tools-latest-windows.zip", zip);
                ZipFile.ExtractToDirectory(zip, root);
                File.Delete(zip);
                status.Text = "Desconectado";
                return File.Exists(adbExe) ? adbExe : null;
            }
            catch (Exception e) { Warn("No se pudo descargar adb: " + e.Message); status.Text = "Desconectado"; return null; }
        }

        // adb deja un proceso en segundo plano, así que no se espera al fin del flujo de salida.
        static string Run(string exe, string args)
        {
            var sb = new StringBuilder();
            var psi = new ProcessStartInfo(exe, args)
            {
                UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardOutput = true, RedirectStandardError = true
            };
            using (var p = new Process { StartInfo = psi })
            {
                p.OutputDataReceived += (s, e) => { if (e.Data != null) lock (sb) sb.AppendLine(e.Data); };
                p.ErrorDataReceived += (s, e) => { if (e.Data != null) lock (sb) sb.AppendLine(e.Data); };
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
                p.WaitForExit(15000);
                System.Threading.Thread.Sleep(300);
                lock (sb) return sb.ToString();
            }
        }
    }
}
