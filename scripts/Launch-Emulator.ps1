<#
.SYNOPSIS
  Launches the visible native Windows test emulator (WHPX) for Media Search.

.DESCRIPTION
  The emulator is test infrastructure, not the owner's phone. Runs the AVD media_native_api35 on
  port 5556 from the Windows Android SDK with its data on D:\Android\avd. Always windowed, with
  snapshots enabled unless -NoSnapshot. Runs in the foreground so the calling shell keeps the
  emulator alive; use the harness' background execution for this script. -Detach starts the
  emulator as an independent process instead, so it survives agent-session restarts; the script
  returns after launch and the emulator keeps running with its window. -Clean asks only this
  emulator's adb serial to shut down, then removes that AVD's stale *.lock files.
#>
[CmdletBinding()]
param(
  [string]$Avd = "media_native_api35",
  [int]$Port = 5556,
  [int]$MemoryMb = 4096,
  [string]$Gpu = "swangle",
  [switch]$Clean,
  [switch]$NoSnapshot,
  [switch]$Detach,
  [switch]$Wipe
)

$ErrorActionPreference = "Stop"

$sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "D:\Android\Sdk" }
$emulator = Join-Path $sdk "emulator\emulator.exe"
$adb = Join-Path $sdk "platform-tools\adb.exe"
$avdHome = if ($env:ANDROID_AVD_HOME) { $env:ANDROID_AVD_HOME } else { "D:\Android\avd" }
$serial = "emulator-$Port"
$avdDir = Join-Path $avdHome "$Avd.avd"

if (-not (Test-Path $emulator)) { throw "Android emulator not found at $emulator" }
if (-not (Test-Path $adb)) { throw "adb not found at $adb" }

$env:ANDROID_AVD_HOME = $avdHome
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_HOME = $sdk

if ($Clean) {
  Write-Output "==> asking $serial to shut down"
  & $adb -s $serial emu kill 2>$null | Out-Null
  for ($i = 0; $i -lt 60; $i++) {
    if (-not ((& $adb devices) -match "^$serial\s")) { break }
    Start-Sleep -Milliseconds 500
  }
  # The serial can vanish before the snapshot write finishes; wait for this AVD's process to exit
  # before touching its lock files. This only observes the process, it never kills it.
  for ($i = 0; $i -lt 60; $i++) {
    $alive =
      Get-CimInstance Win32_Process -Filter "Name='qemu-system-x86_64.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -like "*-avd $Avd*" }
    if (-not $alive) { break }
    Start-Sleep -Milliseconds 500
  }
  if (Test-Path $avdDir) {
    Get-ChildItem -Path $avdDir -Filter *.lock -Recurse -Force -ErrorAction SilentlyContinue |
      Remove-Item -Force -ErrorAction SilentlyContinue
  }
}

$emuArgs = @(
  "-avd", $Avd, "-port", "$Port", "-memory", "$MemoryMb",
  "-gpu", $Gpu, "-no-boot-anim", "-noaudio"
)
if ($NoSnapshot) { $emuArgs += "-no-snapshot" }
if ($Wipe) { $emuArgs += "-wipe-data" }

Write-Output "==> launching $Avd on $serial (${MemoryMb} MB, AVD home $avdHome$(if ($Detach) { ', detached' }))"
if ($Detach) {
  # An independent process outlives the calling shell and agent sessions; the environment
  # variables above are inherited by the child, so ANDROID_AVD_HOME still applies.
  $proc = Start-Process -FilePath $emulator -ArgumentList $emuArgs -WorkingDirectory $sdk -PassThru -WindowStyle Normal
  Write-Output "==> detached emulator pid $($proc.Id)"
} else {
  & $emulator @emuArgs
  if ($LASTEXITCODE -ne 0) { throw "Emulator exited with $LASTEXITCODE" }
}
