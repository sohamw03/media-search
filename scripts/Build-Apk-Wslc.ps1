<#
.SYNOPSIS
  Builds the Media Search APK in an Arch Linux WSL container with wslc.

.DESCRIPTION
  This is the local-container counterpart to scripts/Build-Apk.ps1. It does not
  use the Codespace and it does not install Android/JDK/Gradle tooling on Windows.

  The first run builds a reusable Arch Linux image with JDK 21 and the Android
  SDK. Later runs reuse the image and a named Gradle cache volume. The repository
  is bind-mounted at /workspace, so the APK is written straight into app/build.

  dist/debug.keystore is copied into the container before every build. This is
  the same shared key used by Build-Apk.ps1, so debug and release builds can
  replace each other on the phone. If the keystore does not exist, it is created
  once in dist/ and reused from then on.

.EXAMPLE
  .\scripts\Build-Apk-Wslc.ps1

.EXAMPLE
  .\scripts\Build-Apk-Wslc.ps1 -Task ":app:assembleRelease" -Label "media-search-release"

.EXAMPLE
  .\scripts\Build-Apk-Wslc.ps1 -RebuildImage

.EXAMPLE
  # Emulator build with the x86/x86_64 libraries (phone builds stay ARM-only)
  .\scripts\Build-Apk-Wslc.ps1 -IncludeEmulatorAbis -Label "media-search-debug-x86"
#>
[CmdletBinding()]
param(
  [string]$Task = ":app:assembleDebug",
  [string]$Label = "media-search-debug",
  [switch]$RebuildImage,
  [switch]$RecreateBuilder,
  [switch]$IncludeEmulatorAbis
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$DistDir = Join-Path $RepoRoot "dist"
$ApkFlavor = if ($Task -match "[Rr]elease") { "release" } else { "debug" }
$Image = "media-search-wslc-builder"
$BuilderContainer = "media-search-wslc-builder-run"
$GradleVolume = "media-search-gradle"
$Workspace = "/workspace"

function Write-Step([string]$Text) {
  Write-Output "==> $Text"
}

function Shq([string]$Text) {
  return "'" + ($Text -replace "'", "'\''") + "'"
}

function Invoke-Wslc([string[]]$Arguments, [string]$What) {
  & wslc @Arguments
  if ($LASTEXITCODE -ne 0) {
    throw "$What failed (wslc exit $LASTEXITCODE)"
  }
}

function Ensure-BuilderContainer {
  if ($RecreateBuilder) {
    Write-Step "removing the persistent builder container"
    & wslc remove -f $BuilderContainer *> $null
  }

  & wslc container inspect $BuilderContainer *> $null
  if ($LASTEXITCODE -ne 0) {
    Write-Step "creating the persistent builder container"
    Invoke-Wslc @(
      "create", "--name", $BuilderContainer,
      "-v", "${RepoRoot}:${Workspace}",
      "-v", "${GradleVolume}:/root/.gradle",
      "-w", $Workspace,
      $Image, "sleep", "infinity"
    ) "builder container creation"
    Invoke-Wslc @("start", $BuilderContainer) "builder container start"
    return
  }

  # A stopped container survives Windows restarts; start it before using exec.
  & wslc exec $BuilderContainer true *> $null
  if ($LASTEXITCODE -ne 0) {
    Write-Step "starting the persistent builder container"
    Invoke-Wslc @("start", $BuilderContainer) "builder container start"
  }
}

$dockerfile = @'
FROM archlinux:latest

ENV LANG=C.UTF-8 \
    JAVA_HOME=/usr/lib/jvm/java-21-openjdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    ANDROID_HOME=/opt/android-sdk \
    GRADLE_USER_HOME=/root/.gradle

ENV PATH=${JAVA_HOME}/bin:${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin:${ANDROID_SDK_ROOT}/platform-tools:${PATH}

RUN pacman -Syu --noconfirm --disable-download-timeout \
      jdk21-openjdk unzip curl ca-certificates which bash coreutils \
    && pacman -Scc --noconfirm

RUN mkdir -p ${ANDROID_SDK_ROOT}/cmdline-tools /root/.android \
    && curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip -o /tmp/cmdline-tools.zip \
    && unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_SDK_ROOT}/cmdline-tools \
    && mv ${ANDROID_SDK_ROOT}/cmdline-tools/cmdline-tools ${ANDROID_SDK_ROOT}/cmdline-tools/latest \
    && rm /tmp/cmdline-tools.zip \
    && sdkmanager --version

RUN yes | sdkmanager --licenses >/dev/null 2>&1 || true

RUN sdkmanager --install \
      "platform-tools" \
      "platforms/android-37.0" \
      "build-tools/36.0.0" \
      "build-tools/37.0.0"

CMD ["/bin/bash"]
'@

if (-not (Get-Command wslc -ErrorAction SilentlyContinue)) {
  throw "wslc was not found on PATH. Install WSLc and try again."
}

Write-Step "checking the WSL builder image"
$contextDir = Join-Path ([IO.Path]::GetTempPath()) "media-search-wslc"
New-Item -ItemType Directory -Force -Path $contextDir | Out-Null
$dockerfilePath = Join-Path $contextDir "Dockerfile"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[IO.File]::WriteAllText($dockerfilePath, $dockerfile.Trim() + "`n", $utf8NoBom)

$buildArgs = @("build", "--progress", "plain", "-f", $dockerfilePath, "-t", $Image)
if ($RebuildImage) {
  $buildArgs += "--no-cache"
}
$buildArgs += $contextDir
Invoke-Wslc $buildArgs "builder image build"

Write-Step "preparing the Gradle cache volume"
& wslc volume inspect $GradleVolume *> $null
if ($LASTEXITCODE -ne 0) {
  Invoke-Wslc @("volume", "create", $GradleVolume) "Gradle cache volume creation" | Out-Null
}

Write-Step "preparing the shared debug keystore"
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$keystorePath = Join-Path $DistDir "debug.keystore"
if (-not (Test-Path $keystorePath)) {
  Write-Output "creating $keystorePath"
  $keyCommand = "set -e; keytool -genkeypair -noprompt -keystore /workspace/dist/debug.keystore -storetype JKS -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US'"
  Invoke-Wslc @(
    "run", "--rm",
    "-v", "${RepoRoot}:${Workspace}",
    "-w", $Workspace,
    $Image, "bash", "-lc", $keyCommand
  ) "debug keystore creation"
  if (-not (Test-Path $keystorePath)) {
    throw "keytool completed but $keystorePath is missing"
  }
  Write-Output "created a new shared debug keystore; uninstall an existing app signed with a different key before installing."
}

Ensure-BuilderContainer

Write-Step "building $Task in the warm container"
$extraArgs = if ($IncludeEmulatorAbis) { " -PmediaSearchIncludeEmulatorAbis=true" } else { "" }
$buildScript = @"
set -e
mkdir -p /root/.android
cp /workspace/dist/debug.keystore /root/.android/debug.keystore
chmod 600 /root/.android/debug.keystore
chmod +x /workspace/gradlew
./gradlew $(Shq $Task)$extraArgs --console=plain
"@
$started = Get-Date
Invoke-Wslc @(
  "exec", "-w", $Workspace,
  $BuilderContainer, "bash", "-lc", $buildScript
) "container build"
$seconds = ((Get-Date) - $started).TotalSeconds.ToString("0.0")
Write-Step "build finished in ${seconds}s"

$apkDir = Join-Path $RepoRoot "app\build\outputs\apk\$ApkFlavor"
$apkPath = Join-Path $apkDir "app-$ApkFlavor.apk"

if ($ApkFlavor -eq "release") {
  $unsigned = Join-Path $apkDir "app-release-unsigned.apk"
  if (Test-Path $unsigned) {
    Write-Step "signing the release APK with the shared debug key"
    $signScript = @'
set -e
mkdir -p /root/.android
cp /workspace/dist/debug.keystore /root/.android/debug.keystore
chmod 600 /root/.android/debug.keystore
BT=$(ls -d /opt/android-sdk/build-tools/* | sort -V | tail -1)
"$BT/zipalign" -p -f 4 /workspace/app/build/outputs/apk/release/app-release-unsigned.apk /workspace/app/build/outputs/apk/release/app-aligned.apk
"$BT/apksigner" sign --ks /root/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out /workspace/app/build/outputs/apk/release/app-release.apk /workspace/app/build/outputs/apk/release/app-aligned.apk
rm -f /workspace/app/build/outputs/apk/release/app-aligned.apk
'@
    Invoke-Wslc @(
      "exec", "-w", $Workspace,
      $BuilderContainer, "bash", "-lc", $signScript
    ) "release APK signing"
  }
}

if (-not (Test-Path $apkPath)) {
  $candidate = Get-ChildItem -LiteralPath $apkDir -Filter "*.apk" -ErrorAction SilentlyContinue |
    Where-Object { -not $_.PSIsContainer -and $_.Name -notmatch "unsigned|aligned" } |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1
  if (-not $candidate) {
    throw "BUILD OK but no APK was found in $apkDir"
  }
  $apkPath = $candidate.FullName
}

Write-Step "verifying the APK signature"
$relativeApk = "app/build/outputs/apk/$ApkFlavor/" + (Split-Path -Leaf $apkPath)
$verifyScript = @"
set -e
BT=`$(ls -d /opt/android-sdk/build-tools/* | sort -V | tail -1)
"`$BT/apksigner" verify --print-certs /workspace/$relativeApk
"@
$verifyOutput = & wslc exec -w $Workspace $BuilderContainer bash -lc $verifyScript 2>&1
if ($LASTEXITCODE -ne 0) {
  throw ("APK signature verification failed`n" + (($verifyOutput | ForEach-Object { "$_" }) -join "`n"))
}

New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$destination = Join-Path $DistDir "$Label.apk"
Copy-Item -LiteralPath $apkPath -Destination $destination -Force
$hash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash

Write-Output "--- result ---"
Write-Output "APK: $destination"
Write-Output ("size: {0:N2} MB" -f ((Get-Item -LiteralPath $destination).Length / 1MB))
Write-Output "sha256: $hash"
