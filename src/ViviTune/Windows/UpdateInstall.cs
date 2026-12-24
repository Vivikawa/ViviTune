using System.Diagnostics;

namespace ViviTune.Windows;

// Процесс прежней версии остаётся до подтверждения запуска нового окна.
public static class UpdateInstall
{
    const string Pending = ".vivitune-pending";
    const string Prefix = "ViviTune-backup-";
    const string Owner = ".vivitune-backup";

    public static bool IsPending(string dir) => File.Exists(Path.Combine(dir, Pending));

    public static void Apply(string dir, string stage, Action<string> start)
    {
        var id = Guid.NewGuid().ToString("N");
        var backup = Path.Combine(dir, Prefix + id);
        var marker = Path.Combine(dir, Pending);
        if (File.Exists(marker)) throw new IOException("Сначала завершите восстановление ViviTune.");
        foreach (var file in AppUpdate.Files)
            if (!File.Exists(Path.Combine(stage, file))) throw new InvalidDataException("Неполное обновление.");
        Directory.CreateDirectory(backup);
        File.WriteAllText(Path.Combine(backup, Owner), id);
        var temp = Path.Combine(stage, Pending);
        File.WriteAllText(temp, id);
        File.Move(temp, marker);
        try
        {
            foreach (var file in AppUpdate.Files)
            {
                var target = Path.Combine(dir, file);
                var source = Path.Combine(stage, file);
                if (File.Exists(target)) File.Replace(source, target, Path.Combine(backup, file));
                else
                {
                    File.WriteAllText(Path.Combine(backup, file + ".absent"), "");
                    File.Move(source, target);
                }
            }
            start(id);
        }
        catch
        {
            Recover(dir);
            throw;
        }
        File.Delete(marker);
        Prune(dir, id);
    }

    public static bool Recover(string dir)
    {
        var marker = Path.Combine(dir, Pending);
        if (!File.Exists(marker)) return false;
        var id = File.ReadAllText(marker);
        if (!Guid.TryParseExact(id, "N", out _)) throw new InvalidDataException("Повреждён журнал обновления.");
        var backup = Path.Combine(dir, Prefix + id);
        if (!Owned(backup, id)) throw new IOException("Нет резервной копии обновления.");
        foreach (var file in AppUpdate.Files)
        {
            var old = Path.Combine(backup, file);
            var target = Path.Combine(dir, file);
            if (File.Exists(old))
            {
                // При откате родитель выполняется из old, при следующем запуске занят уже target.
                try { File.Move(old, target, overwrite: true); }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException)
                {
                    File.Replace(old, target, old + ".failed");
                }
            }
            else if (File.Exists(old + ".absent")) File.Delete(target);
        }
        File.Delete(marker);
        try { RemoveBackup(backup); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { } // .failed может ещё выполняться
        return true;
    }

    static bool Owned(string path, string id) =>
        Directory.Exists(path) && !File.GetAttributes(path).HasFlag(FileAttributes.ReparsePoint)
        && File.Exists(Path.Combine(path, Owner)) && File.ReadAllText(Path.Combine(path, Owner)) == id;

    static void RemoveBackup(string path)
    {
        foreach (var name in AppUpdate.Files)
        {
            File.Delete(Path.Combine(path, name));
            File.Delete(Path.Combine(path, name + ".absent"));
            File.Delete(Path.Combine(path, name + ".failed"));
        }
        File.Delete(Path.Combine(path, Owner));
        if (!Directory.EnumerateFileSystemEntries(path).Any()) Directory.Delete(path);
    }

    static void Prune(string dir, string keep)
    {
        try
        {
            foreach (var path in Directory.EnumerateDirectories(dir, Prefix + "*"))
            {
                var id = Path.GetFileName(path)[Prefix.Length..];
                if (id != keep && Guid.TryParseExact(id, "N", out _) && Owned(path, id)) RemoveBackup(path);
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { } // следующая установка повторит очистку
    }

    static string Signal(string id) => "ViviTune.Update." + id;

    public static EventWaitHandle? OpenSignal(string dir, string[] args)
    {
        if (args is not ["--updated", var id] || !Guid.TryParseExact(id, "N", out _)
            || !File.Exists(Path.Combine(dir, Pending)) || File.ReadAllText(Path.Combine(dir, Pending)) != id) return null;
        return EventWaitHandle.TryOpenExisting(Signal(id), out var signal) ? signal : null;
    }

    public static void StartAndWait(string exe, string id)
    {
        using var ready = new EventWaitHandle(false, EventResetMode.ManualReset, Signal(id));
        using var child = Process.Start(new ProcessStartInfo(exe) { ArgumentList = { "--updated", id }, WorkingDirectory = Path.GetDirectoryName(exe)! })
            ?? throw new IOException("Не удалось запустить обновление.");
        var timer = Stopwatch.StartNew();
        while (timer.Elapsed < TimeSpan.FromSeconds(30))
        {
            if (ready.WaitOne(100) && !child.HasExited) return;
            if (child.HasExited) throw new IOException("Новая версия завершилась до открытия окна.");
        }
        if (!child.HasExited) { child.Kill(); child.WaitForExit(5000); }
        throw new TimeoutException("Новая версия не подтвердила запуск.");
    }
}
