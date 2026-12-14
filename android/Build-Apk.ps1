# Windows, PowerShell 7, JDK 21 and Android SDK 35. Signs a local preview APK.
param(
    [Parameter(Mandatory)][string]$Aar,
    [Parameter(Mandatory)][string]$OutputDir,
    [string]$Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$Aar = (Resolve-Path $Aar).Path
$OutputDir = [IO.Path]::GetFullPath($OutputDir)
$bt = Join-Path $Sdk 'build-tools/35.0.0'
$androidJar = Join-Path $Sdk 'platforms/android-35/android.jar'
New-Item -ItemType Directory -Force $OutputDir | Out-Null
$stage = New-Item -ItemType Directory (Join-Path $OutputDir ([Guid]::NewGuid().ToString('N')))
$classes = New-Item -ItemType Directory (Join-Path $stage 'classes')
$assets = New-Item -ItemType Directory (Join-Path $stage 'assets')
Copy-Item "$PSScriptRoot/../LICENSE" "$assets/LICENSE.txt"
Set-Content "$assets/engine-source.txt" 'Podkop Engine 1.14.9-r32 (GPL-3.0-or-later): https://github.com/podkop-net/sing-box/tree/2cd24788c2cf1ccf97a9630f7ba221d072ab9b4a'
Push-Location $stage
try {
    jar xf $Aar
    $sources = (Get-ChildItem "$PSScriptRoot/src" -Filter '*.java' -Recurse).FullName
    javac -encoding UTF-8 --release 8 -classpath "$androidJar;classes.jar" -d $classes @sources
    jar cf app.jar -C $classes .
    New-Item -ItemType Directory 'dex','lib/arm64-v8a' | Out-Null
    & "$bt/d8.bat" --min-api 26 --lib $androidJar --output dex app.jar classes.jar
    Copy-Item jni/arm64-v8a/*.so lib/arm64-v8a/
    & "$bt/aapt2.exe" compile --dir "$PSScriptRoot/res" -o resources.zip
    & "$bt/aapt2.exe" link resources.zip -I $androidJar --manifest "$PSScriptRoot/AndroidManifest.xml" -A $assets -o unsigned.apk
    jar uf unsigned.apk -C dex . lib
    & "$bt/zipalign.exe" -f -P 16 4 unsigned.apk aligned.apk
    $key = Join-Path $OutputDir 'preview.p12'
    if (!(Test-Path $key)) {
        keytool -genkeypair -keystore $key -storetype PKCS12 -storepass android -keypass android -alias preview -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=ViviTune Local Preview'
    }
    $apk = Join-Path $OutputDir 'ViviTune-Android-arm64-preview.apk'
    & "$bt/apksigner.bat" sign --ks $key --ks-pass pass:android --out $apk aligned.apk
    & "$bt/apksigner.bat" verify --verbose $apk
    Get-FileHash $apk
} finally {
    Pop-Location
}
