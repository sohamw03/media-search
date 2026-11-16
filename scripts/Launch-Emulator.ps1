<#
.SYNOPSIS
  Launches the visible test emulator inside the Arch WSL distro.

.DESCRIPTION
  The emulator is test infrastructure, not the owner's phone. Always launched with a window
  (no -no-window). A detached Python launcher is used because WSL reaps plain `&` jobs when the
  wsl.exe call exits. Use `adb devices` to confirm it is online.
#>
[CmdletBinding()]
param(
  [string]$Distro = "arch",
  [string]$Avd = "media_test_api35",
  [int]$Port = 5554,
  [switch]$Wait
)

$ErrorActionPreference = "Stop"

$python = @"
import os
import subprocess

env = os.environ.copy()
env["JAVA_HOME"] = "/usr/lib/jvm/java-21-openjdk"
env["PATH"] = "/usr/lib/jvm/java-21-openjdk/bin:/opt/android-sdk/emulator:/opt/android-sdk/platform-tools:" + env.get("PATH", "")
log = open("/tmp/media-emulator.log", "w")
p = subprocess.Popen(
    ["/opt/android-sdk/emulator/emulator", "-avd", "$Avd", "-noaudio", "-no-boot-anim",
     "-gpu", "swiftshader", "-memory", "2048", "-port", "$Port"],
    stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
    start_new_session=True, env=env,
)
print("emulator pid:", p.pid)
"@

$encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($python))
wsl -d $Distro -- zsh -c "echo $encoded | base64 -d > /tmp/media_launch_emu.py && python3 /tmp/media_launch_emu.py"
if ($LASTEXITCODE -ne 0) { throw "Could not launch emulator in $Distro" }

if ($Wait) {
  adb wait-for-device
  for ($i = 0; $i -lt 90; $i++) {
    $boot = (adb shell getprop sys.boot_completed 2>$null | Out-String).Trim()
    if ($boot -eq "1") { Write-Output "emulator booted"; break }
    Start-Sleep -Seconds 5
  }
}
adb devices
