using Avalonia.Threading;
using ViviTune.Windows;

namespace ViviTune.Ui;

internal static class UpdateController
{
    public static void Attach(MainWindow window, ViewState state, Func<bool> canInstall, Action cancelAuto, Action shutdown)
    {
        var dir = AppContext.BaseDirectory;
        var page = window.Preferences;
        AppUpdate? available = null;
        async Task CheckUpdates()
        {
            if (!page.CheckUpdate.IsEnabled) return;
            page.CheckUpdate.IsEnabled = page.InstallUpdate.IsEnabled = false;
            page.UpdateStatus.Text = "Проверяем GitHub…";
            try
            {
                available = await AppUpdate.Check(typeof(App).Assembly.GetName().Version!);
                page.InstallUpdate.IsVisible = available != null;
                window.Title = available == null ? "ViviTune" : $"ViviTune · доступна {available.Version} в настройках";
                page.UpdateStatus.Text = available == null ? "Установлена последняя версия." : $"Доступна версия {available.Version}.";
            }
            catch (Exception e)
            {
                available = null;
                page.InstallUpdate.IsVisible = false;
                window.Title = "ViviTune";
                page.UpdateStatus.Text = "Не удалось проверить GitHub. Повторите позже.";
                state.AddLog("Проверка обновлений: " + e.Message);
            }
            finally { page.CheckUpdate.IsEnabled = page.InstallUpdate.IsEnabled = true; }
        }
        bool CanInstall()
        {
            if (state.SaveError != null) page.UpdateStatus.Text = "Проверьте сохранение настроек перед установкой.";
            else if (!canInstall() || state.Pinging || state.Fetching)
                page.UpdateStatus.Text = "Отключитесь и дождитесь завершения проверки серверов.";
            else return true;
            return false;
        }
        page.CheckUpdate.Click += async (_, _) => await CheckUpdates();
        page.InstallUpdate.Click += async (_, _) =>
        {
            if (available == null || !CanInstall()) return;
            var exe = Path.Combine(dir, "ViviTune.exe");
            if (!string.Equals(Environment.ProcessPath, exe, StringComparison.OrdinalIgnoreCase))
            {
                page.UpdateStatus.Text = "Запустите ViviTune.exe из папки программы.";
                return;
            }
            cancelAuto();
            page.CheckUpdate.IsEnabled = page.InstallUpdate.IsEnabled = false;
            page.UpdateStatus.Text = $"Скачиваем и проверяем {available.Version}…";
            string? stage = null;
            try
            {
                stage = await available.Download(dir);
                if (!CanInstall()) return;
                Program.PendingStage = stage;
                stage = null;
                shutdown();
            }
            catch (Exception e)
            {
                page.UpdateStatus.Text = "Установка не удалась. Подробности в логе.";
                state.AddLog("Обновление: " + e.Message);
            }
            finally
            {
                page.CheckUpdate.IsEnabled = page.InstallUpdate.IsEnabled = true;
                if (stage != null)
                    try { Directory.Delete(stage, true); }
                    catch (Exception e) { state.AddLog("Очистка обновления: " + e.Message); }
            }
        };
        Dispatcher.UIThread.Post(async () => await CheckUpdates());
    }
}
