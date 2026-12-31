# Windows, PowerShell 7, JDK 21 and Android SDK 35. Reuse the output directory to keep the signing key.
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
$zxing = Join-Path $OutputDir 'core-3.6.0.jar'
if (!(Test-Path -LiteralPath $zxing)) {
    Invoke-WebRequest 'https://repo.maven.apache.org/maven2/com/google/zxing/core/3.6.0/core-3.6.0.jar' -OutFile $zxing
}
if ((Get-FileHash -LiteralPath $zxing).Hash -ne '79F35EDDFE9D72B3A0C84324A712D6FD4C14263E34CFF15CB2AB1F3FAD6E5392') {
    throw 'Unexpected ZXing Core SHA-256'
}
$stage = New-Item -ItemType Directory (Join-Path $OutputDir ([Guid]::NewGuid().ToString('N')))
$classes = New-Item -ItemType Directory (Join-Path $stage 'classes')
$assets = New-Item -ItemType Directory (Join-Path $stage 'assets')
Copy-Item "$PSScriptRoot/../LICENSE" "$assets/LICENSE.txt"
Copy-Item "$PSScriptRoot/ZXing-LICENSE.txt" $assets
Set-Content "$assets/engine-source.txt" 'Podkop Engine 1.14.11-r35 (GPL-3.0-or-later): https://github.com/podkop-net/sing-box/tree/e3b4eb31bf4ec8dc91419bdad5f55b5b4d9c92c5'
Push-Location $stage
try {
    jar xf $Aar
    & "$bt/aapt2.exe" compile --dir "$PSScriptRoot/res" -o resources.zip
    & "$bt/aapt2.exe" link resources.zip -I $androidJar --manifest "$PSScriptRoot/AndroidManifest.xml" -A $assets --java generated -o unsigned.apk
    $sources = (Get-ChildItem "$PSScriptRoot/src" -Filter '*.java' -Recurse).FullName
    $classpath = "$androidJar;classes.jar;$zxing"
    javac -encoding UTF-8 --release 8 -classpath $classpath -d $classes @sources generated/dev/vivitune/android/R.java
    javac -encoding UTF-8 --release 8 -classpath "$classes;$classpath" -d tests "$PSScriptRoot/tests/AndroidTest.java"
    java -ea -classpath "tests;$classes;$classpath" dev.vivitune.android.AndroidTest
    jar cf app.jar -C $classes .
    New-Item -ItemType Directory 'dex','lib/arm64-v8a' | Out-Null
    & "$bt/d8.bat" --min-api 26 --lib $androidJar --output dex app.jar classes.jar $zxing
    Copy-Item jni/arm64-v8a/*.so lib/arm64-v8a/
    jar uf unsigned.apk -C dex . lib
    & "$bt/zipalign.exe" -f -P 16 4 unsigned.apk aligned.apk
    $key = Join-Path $OutputDir 'preview.p12'
    if (!(Test-Path $key)) {
        keytool -genkeypair -keystore $key -storetype PKCS12 -storepass android -keypass android -alias preview -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=ViviTune Local Preview'
    }
    $version = ([xml](Get-Content -Raw "$PSScriptRoot/AndroidManifest.xml")).manifest.versionName
    $apk = Join-Path $OutputDir "ViviTune-Android-$version-arm64.apk"
    & "$bt/apksigner.bat" sign --ks $key --ks-pass pass:android --out $apk aligned.apk
    & "$bt/apksigner.bat" verify --verbose $apk
    Get-FileHash $apk
} finally {
    Pop-Location
}
