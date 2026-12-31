# Build from an isolated checkout of the pinned Podkop revision.
param(
    [Parameter(Mandatory)][string]$OutputDir,
    [string]$Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$commit = 'e01bbc4d12e0e84a89e486af01033bfa1334aa63'
$env:ANDROID_HOME = (Resolve-Path $Sdk).Path
$env:ANDROID_NDK_HOME = Join-Path $env:ANDROID_HOME 'ndk/28.2.13676358'
$env:GOTOOLCHAIN = 'go1.26.12'
New-Item -ItemType Directory -Force $OutputDir | Out-Null
$OutputDir = (Resolve-Path $OutputDir).Path
$src = Join-Path $OutputDir 'podkop'
git init -q $src
git -C $src fetch -q --depth 1 https://github.com/podkop-net/sing-box.git $commit
git -C $src checkout -q --detach FETCH_HEAD
Push-Location $src
try {
    New-Item -ItemType Directory -Force vivitune-binding | Out-Null
    Copy-Item "$PSScriptRoot/engine/*.go" vivitune-binding/
    $env:GOBIN = $OutputDir
    $env:PATH = "$OutputDir;$env:PATH"
    go install github.com/sagernet/gomobile/cmd/gomobile github.com/sagernet/gomobile/cmd/gobind
    go test ./vivitune-binding
    $flags = '-X github.com/sagernet/sing-box/constant.Version=1.14.12-pdk-r36 -X runtime.godebugDefault=multipathtcp=0,tlssha1=1 -checklinkname=0 -s -w -buildid='
    & "$OutputDir/gomobile.exe" bind -target android/arm64 -androidapi 26 -javapkg io.nekohasekai -libname box -trimpath -ldflags $flags -tags 'with_gvisor,with_quic,with_utls,with_clash_api,badlinkname,tfogo_checklinkname0' -o "$OutputDir/libbox.aar" ./experimental/libbox ./vivitune-binding
} finally {
    Pop-Location
}
