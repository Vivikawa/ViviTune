#requires -Version 7.4
# Run from the Windows checkout with the Android worktree at artifacts/android-preview.
param([string]$Sdk = $env:ANDROID_HOME)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path $PSScriptRoot
$android = "$root/artifacts/android-preview/android"
if (!$Sdk) { $Sdk = "$root/artifacts/android-spike/sdk" }
$Sdk = (Resolve-Path $Sdk).Path
$sh = (Resolve-Path "$(Split-Path (Get-Command git.exe).Source)/../bin/sh.exe").Path

$repo = 'repos/podkop-net/podkop-engine'
$tag = gh api "$repo/releases/latest" --jq .tag_name
if ($tag -cnotmatch '^v(1\.14\.\d+)-r(\d+)$') { throw "Unsupported engine tag: $tag" }
$version, $release = $Matches[1], $Matches[2]
$lines = gh api "$repo/contents/versions.env?ref=$tag" -H 'Accept: application/vnd.github.raw+json'
$pins = ConvertFrom-StringData (($lines -cmatch '^(SB_1_14_(VERSION|RELEASE|FORK_COMMIT)|GO_VERSION)=' -replace '\s+#.*$') -join "`n")
$commit = $pins.SB_1_14_FORK_COMMIT
$go = $pins.GO_VERSION
if ($pins.SB_1_14_VERSION -cne $version -or $pins.SB_1_14_RELEASE -cne $release -or
    $commit -cnotmatch '^[0-9a-f]{40}$' -or $go -cnotmatch '^1\.\d+\.\d+$') {
    throw "Invalid versions.env for $tag"
}
Write-Host "Podkop Engine $tag ($commit), Go $go"

# Check every location before writing either worktree.
$edits = @{}
function Update-Pin($file, $pattern, $value) {
    if (!$edits.ContainsKey($file)) { $edits[$file] = [IO.File]::ReadAllText($file) }
    if ([regex]::Matches($edits[$file], $pattern).Count -ne 1) { throw "Expected one $pattern in $file" }
    $edits[$file] = $edits[$file] -creplace $pattern, $value
}
$win = "$PSScriptRoot/build-sing-box.sh"
$aar = "$android/Build-Engine.ps1"
$apk = "$android/Build-Apk.ps1"
$notices = "$root/THIRD-PARTY-NOTICES.txt"
$readme = "$root/README.md"
foreach ($file in $win, $aar, $notices) {
    Update-Pin $file '\d+\.\d+\.\d+-pdk-r\d+' "$version-pdk-r$release"
}
foreach ($file in $win, $aar) {
    Update-Pin $file 'go1\.\d+\.\d+' "go$go"
    Update-Pin $file '[0-9a-f]{40}' $commit
}
foreach ($file in $apk, $notices, $readme) {
    Update-Pin $file 'sing-box/tree/[0-9a-f]{40}' "sing-box/tree/$commit"
}
Update-Pin $apk 'Podkop Engine [\d.]+-r\d+' "Podkop Engine $version-r$release"
Update-Pin $readme 'компилятор 1\.\d+\.\d+' "компилятор $go"
Update-Pin $readme 'форк sing-box [\d.]+' "форк sing-box $version"
Update-Pin "$root/src/ViviTune/Ui/SettingsPage.axaml.cs" 'sing-box [\d.]+ \(podkop-engine r\d+\)' "sing-box $version (podkop-engine r$release)"
foreach ($file in $edits.Keys) {
    if ($edits[$file] -cne [IO.File]::ReadAllText($file)) { [IO.File]::WriteAllText($file, $edits[$file]) }
}

$info = & $sh $win
if ($info -cnotcontains "sing-box version $version-pdk-r$release" -or $info -cnotcontains "Revision: $commit") {
    throw "Unexpected Windows engine: $info"
}
dotnet run --project "$root/src/ViviTune.Tests" -c Release | Where-Object { $_ -notlike 'ok:*' }
$out = "$root/artifacts/android-spike/r$release"
pwsh -NoProfile -File $aar -OutputDir $out -Sdk $Sdk
if ((git -C "$out/podkop" rev-parse HEAD) -cne $commit -or !(Test-Path "$out/libbox.aar")) {
    throw 'Unexpected Android engine'
}
Write-Host "Verified $tag. Android AAR: $out/libbox.aar"
