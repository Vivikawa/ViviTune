using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;

namespace ViviTune.Windows;

public sealed record AppUpdate(Version Version, string Digest, long Size)
{
    const string Repo = "Vivikawa/ViviTune";
    const int MaxZip = 128 * 1024 * 1024;
    internal static readonly string[] Files = ["sing-box.exe", "LICENSE.txt", "THIRD-PARTY-NOTICES.txt", "ViviTune.exe"];
    static readonly HttpClient GitHub = new() { Timeout = TimeSpan.FromMinutes(5), MaxResponseContentBufferSize = MaxZip };
    static string Asset(Version version) => $"ViviTune-{version}-win-x64.zip";

    static AppUpdate() => GitHub.DefaultRequestHeaders.UserAgent.ParseAdd("ViviTune/Windows");

    public static async Task<AppUpdate?> Check(Version current)
    {
        using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(15));
        var data = await GitHub.GetByteArrayAsync($"https://api.github.com/repos/{Repo}/releases/latest", timeout.Token);
        return Parse(data, current);
    }

    public static AppUpdate? Parse(byte[] data, Version current)
    {
        using var doc = JsonDocument.Parse(data);
        var release = doc.RootElement;
        if (release.GetProperty("draft").GetBoolean() || release.GetProperty("prerelease").GetBoolean()) return null;
        var tag = release.GetProperty("tag_name").GetString();
        if (tag == null || !tag.StartsWith('v') || !Version.TryParse(tag[1..], out var version)
            || version.Build < 0 || version.Revision >= 0 || tag != $"v{version}")
            throw new InvalidDataException("Неизвестный формат версии GitHub.");
        if (version <= current) return null;
        foreach (var asset in release.GetProperty("assets").EnumerateArray())
        {
            if (asset.GetProperty("name").GetString() != Asset(version)) continue;
            var digest = asset.GetProperty("digest").GetString();
            var size = asset.GetProperty("size").GetInt64();
            if (size is > 0 and <= MaxZip && digest is { Length: 71 } && digest.StartsWith("sha256:", StringComparison.Ordinal)
                && digest[7..].All(Uri.IsHexDigit)) return new(version, digest[7..], size);
        }
        throw new InvalidDataException("В релизе нет ZIP для Windows x64 с SHA-256.");
    }

    public async Task<string> Download(string dir)
    {
        var data = await GitHub.GetByteArrayAsync($"https://github.com/{Repo}/releases/download/v{Version}/{Asset(Version)}").ConfigureAwait(false);
        var stage = Stage(dir, data);
        try
        {
            VerifyVersion(Path.Combine(stage, "ViviTune.exe"));
            return stage;
        }
        catch { Directory.Delete(stage, true); throw; }
    }

    public void VerifyVersion(string exe)
    {
        var info = System.Diagnostics.FileVersionInfo.GetVersionInfo(exe);
        if (info.ProductName != "ViviTune" || info.FileMajorPart != Version.Major ||
            info.FileMinorPart != Version.Minor || info.FileBuildPart != Version.Build || info.FilePrivatePart != 0)
            throw new InvalidDataException($"Версия ViviTune.exe не соответствует релизу v{Version}.");
    }

    public string Stage(string dir, byte[] data)
    {
        if (data.Length != Size || !Convert.ToHexString(SHA256.HashData(data)).Equals(Digest, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Размер или SHA-256 обновления не совпадает.");
        using var zip = new ZipArchive(new MemoryStream(data));
        if (zip.Entries.Count != Files.Length || Files.Any(f => zip.GetEntry(f) is not { Length: > 0 and <= MaxZip }))
            throw new InvalidDataException("Неожиданный состав архива ViviTune.");
        var stage = Directory.CreateDirectory(Path.Combine(dir, ".vivitune-" + Guid.NewGuid().ToString("N"))).FullName;
        try
        {
            foreach (var file in Files) zip.GetEntry(file)!.ExtractToFile(Path.Combine(stage, file));
            return stage;
        }
        catch { Directory.Delete(stage, true); throw; }
    }
}
