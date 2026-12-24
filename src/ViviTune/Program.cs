using System.Diagnostics;
using System.Runtime.InteropServices;
using Avalonia;
using ViviTune.Windows;

namespace ViviTune
{
    static class Program
    {
        internal static string? PendingStage;
        internal static EventWaitHandle? UpdateReady;

        [STAThread]
        static int Main(string[] args)
        {
            var dir = AppContext.BaseDirectory;
            var exe = Path.Combine(dir, "ViviTune.exe");
            using var show = new EventWaitHandle(false, EventResetMode.AutoReset, Ui.App.ShowSignal);
            using (var m = new Mutex(true, "ViviTune.SingleInstance", out bool created))
            {
                // Только процесс обновления наследует роль единственного экземпляра до выхода прежнего.
                using var ready = UpdateInstall.OpenSignal(dir, args);
                if (!created && ready == null)
                {
                    if (args.Contains(Autostart.Flag)) return 0;
                    Native.AllowAnyForeground();
                    show.Set();
                    return 0;
                }
                UpdateReady = ready;
                bool restored;
                try { restored = ready == null && UpdateInstall.Recover(dir); }
                catch (Exception e) { return Report("Не удалось восстановить ViviTune. " + e.Message); }
                if (!restored)
                {
                    int result = BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
                    if (PendingStage == null) return result;
                    try
                    {
                        UpdateInstall.Apply(dir, PendingStage, id => UpdateInstall.StartAndWait(exe, id));
                        return 0;
                    }
                    catch (Exception e)
                    {
                        if (UpdateInstall.IsPending(dir))
                            return Report("Не удалось завершить обновление. Запустите ViviTune снова. " + e.Message);
                        Report("Обновление не установлено. " + e.Message);
                    }
                    finally
                    {
                        try { Directory.Delete(PendingStage, true); }
                        catch (IOException) { }
                        catch (UnauthorizedAccessException) { }
                    }
                }
            }
            try { Process.Start(exe)?.Dispose(); return 0; }
            catch (Exception e) { return Report("Запустите восстановленную версию вручную. " + e.Message); }
        }

        static int Report(string message)
        {
            MessageBox(IntPtr.Zero, message, "ViviTune", 0x10);
            return 1;
        }

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        static extern int MessageBox(IntPtr owner, string text, string title, uint type);

        public static AppBuilder BuildAvaloniaApp() =>
            AppBuilder.Configure<Ui.App>().UsePlatformDetect().WithInterFont();
    }
}
