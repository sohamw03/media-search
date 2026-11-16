<#
.SYNOPSIS
  Launches the visible test emulator inside the Arch WSL distro.

.DESCRIPTION
  The emulator is test infrastructure, not the owner's phone. Always launched with a window
  (no -no-window). Runs in the foreground by default so the calling shell keeps WSL alive; use
  the harness' background execution for this script. -Clean removes stale emulator processes,
  AVD locks and adb state before launching.
#>
[CmdletBinding()]
param(
  [string]$Distro = "arch",
  [string]$Avd = "media_test_api35",
  [int]$Port = 5554,
  [int]$MemoryMb = 3072,
  [switch]$Clean,
  [switch]$NoSnapshot,
  [switch]$Wait
)

$ErrorActionPreference = "Stop"

if ($Clean) {
  Write-Output "==> cleaning stale emulator state"
  # Wait for the old process to actually exit before clearing its AVD locks; otherwise it recreates
  # multiinstance.lock after us and the new launch fails with "multiple emulators with the same AVD".
  wsl -d $Distro -- zsh -c 'pkill -f qemu-system-x86_64 >/dev/null 2>&1 || true'
  for ($i = 0; $i -lt 30; $i++) {
    $alive = wsl -d $Distro -- zsh -c 'pgrep -f qemu-system-x86_64 >/dev/null 2>&1 && echo ALIVE || echo GONE'
    if (($alive | Out-String).Trim() -eq "GONE") { break }
    Start-Sleep -Seconds 1
  }
  wsl -d $Distro -- zsh -c 'rm -f ~/.android/avd/*.avd/*.lock'
  & adb kill-server 2>$null | Out-Null
  Start-Sleep -Seconds 2
}

$snapshotArg = if ($NoSnapshot) { "-no-snapshot" } else { "" }
$emuArgs = @(
  "/opt/android-sdk/emulator/emulator", "-avd", $Avd, "-noaudio", "-no-boot-anim",
  "-gpu", "swiftshader", "-memory", "$MemoryMb", "-port", "$Port", $snapshotArg
) | Where-Object { $_ -ne "" }

$env:JAVA_HOME = "/usr/lib/jvm/java-21-openjdk"
$env:PATH = "/usr/lib/jvm/java-21-openjdk/bin:/opt/android-sdk/emulator:/opt/android-sdk/platform-tools:$env:PATH"
Write-Output "==> launching $Avd on port $Port (${MemoryMb} MB)"
& wsl -d $Distro -- zsh -c ($emuArgs -join " ")
if ($LASTEXITCODE -ne 0) { throw "Emulator exited with $LASTEXITCODE" }
