$ErrorActionPreference = "Stop"

$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$StageRoot = Join-Path $env:TEMP "FxxkHaoceLSPosed-stage"
$WorkRoot = Join-Path $env:TEMP "FxxkHaoceLSPosed-build"
$FinalBuildDir = Join-Path $ProjectRoot "build"

function Invoke-Checked {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(ValueFromRemainingArguments = $true)][string[]]$Arguments
    )
    & $FilePath @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "Command failed ($LASTEXITCODE): $FilePath $($Arguments -join ' ')"
    }
}

$SdkRoot = $env:ANDROID_HOME
if (-not $SdkRoot) { $SdkRoot = $env:ANDROID_SDK_ROOT }
if (-not $SdkRoot) { $SdkRoot = Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not (Test-Path $SdkRoot)) { throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT." }

$Platform = Get-ChildItem -LiteralPath (Join-Path $SdkRoot "platforms") -Directory |
    Sort-Object Name -Descending |
    Select-Object -First 1
$BuildTools = Get-ChildItem -LiteralPath (Join-Path $SdkRoot "build-tools") -Directory |
    Sort-Object Name -Descending |
    Select-Object -First 1
if (-not $Platform) { throw "No Android platform found under $SdkRoot\platforms" }
if (-not $BuildTools) { throw "No Android build-tools found under $SdkRoot\build-tools" }

$AndroidJar = Join-Path $Platform.FullName "android.jar"
$Aapt2 = Join-Path $BuildTools.FullName "aapt2.exe"
$D8 = Join-Path $BuildTools.FullName "d8.bat"
$Zipalign = Join-Path $BuildTools.FullName "zipalign.exe"
$ApkSigner = Join-Path $BuildTools.FullName "apksigner.bat"

$BuildDir = $WorkRoot
$StubClasses = Join-Path $BuildDir "stubs"
$Classes = Join-Path $BuildDir "classes"
$ClassesJar = Join-Path $BuildDir "classes.jar"
$DexDir = Join-Path $BuildDir "dex"
$CompiledRes = Join-Path $BuildDir "compiled-res.zip"
$UnsignedApk = Join-Path $BuildDir "FxxkHaoce-unsigned.apk"
$AlignedApk = Join-Path $BuildDir "FxxkHaoce-aligned.apk"
$SignedApk = Join-Path $BuildDir "FxxkHaoce.apk"
$Keystore = Join-Path $BuildDir "debug.keystore"

if (Test-Path $StageRoot) { Remove-Item -LiteralPath $StageRoot -Recurse -Force }
if (Test-Path $BuildDir) { Remove-Item -LiteralPath $BuildDir -Recurse -Force }
if (Test-Path $FinalBuildDir) { Remove-Item -LiteralPath $FinalBuildDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $StageRoot, $FinalBuildDir | Out-Null
Copy-Item -LiteralPath (Join-Path $ProjectRoot "src") -Destination (Join-Path $StageRoot "src") -Recurse
Copy-Item -LiteralPath (Join-Path $ProjectRoot "stubs") -Destination (Join-Path $StageRoot "stubs") -Recurse

New-Item -ItemType Directory -Force -Path $StubClasses, $Classes, $DexDir | Out-Null

$StubSources = Get-ChildItem -LiteralPath (Join-Path $StageRoot "stubs") -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$MainSources = Get-ChildItem -LiteralPath (Join-Path $StageRoot "src\main\java") -Recurse -Filter *.java | ForEach-Object { $_.FullName }

$StubJavacArgs = @("-encoding", "UTF-8", "-source", "8", "-target", "8", "-cp", $AndroidJar, "-d", $StubClasses) + $StubSources
$MainJavacArgs = @("-encoding", "UTF-8", "-source", "8", "-target", "8", "-cp", "$AndroidJar;$StubClasses", "-d", $Classes) + $MainSources
Invoke-Checked "javac" @StubJavacArgs
Invoke-Checked "javac" @MainJavacArgs

$AaptCompileArgs = @("compile", "--dir", (Join-Path $StageRoot "src\main\res"), "-o", $CompiledRes)
$AaptLinkArgs = @(
    "link",
    "-I", $AndroidJar,
    "--manifest", (Join-Path $StageRoot "src\main\AndroidManifest.xml"),
    "-A", (Join-Path $StageRoot "src\main\assets"),
    "-R", $CompiledRes,
    "--auto-add-overlay",
    "-o", $UnsignedApk
)
Invoke-Checked $Aapt2 @AaptCompileArgs
Invoke-Checked $Aapt2 @AaptLinkArgs

Invoke-Checked "jar" "cf" $ClassesJar "-C" $Classes "."
$D8Args = @("--min-api", "23", "--lib", $AndroidJar, "--output", $DexDir, $ClassesJar)
Invoke-Checked $D8 @D8Args
Invoke-Checked "jar" "uf" $UnsignedApk "-C" $DexDir "classes.dex"

$ZipalignArgs = @("-f", "4", $UnsignedApk, $AlignedApk)
Invoke-Checked $Zipalign @ZipalignArgs

if (-not (Test-Path $Keystore)) {
    $KeytoolArgs = @(
        "-genkeypair",
        "-keystore", $Keystore,
        "-storepass", "android",
        "-keypass", "android",
        "-alias", "debug",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=FxxkHaoce,O=YSJohnson,C=CN"
    )
    Invoke-Checked "keytool" @KeytoolArgs
}

$SignArgs = @(
    "sign",
    "--ks", $Keystore,
    "--ks-pass", "pass:android",
    "--key-pass", "pass:android",
    "--out", $SignedApk,
    $AlignedApk
)
Invoke-Checked $ApkSigner @SignArgs

$VerifyArgs = @("verify", "--verbose", $SignedApk)
Invoke-Checked $ApkSigner @VerifyArgs
Copy-Item -LiteralPath $SignedApk -Destination (Join-Path $FinalBuildDir "FxxkHaoce.apk") -Force
Copy-Item -LiteralPath $Keystore -Destination (Join-Path $FinalBuildDir "debug.keystore") -Force
Write-Host "Built: $(Join-Path $FinalBuildDir 'FxxkHaoce.apk')"
