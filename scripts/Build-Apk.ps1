<#
.SYNOPSIS
  Builds the Media Search Android APK on the media-search Codespace and downloads it.

.DESCRIPTION
  The Codespace is a build server only: JDK 21 + Android SDK, no emulator,
  no usable git credentials. So this script never uses git remotely. The
  local tree is wipe-synced up as one gzip tarball over `gh codespace ssh`
  (remote sources deleted first, except Gradle build caches), Gradle runs
  there, and the APK comes back the same way.

  Adapted from ../pomo/scripts/Build-Apk.ps1 — same sync/build/pull flow,
  different repo path, labels and research-artifact excludes.

.EXAMPLE
  .\scripts\Build-Apk.ps1
  .\scripts\Build-Apk.ps1 -Task ":app:assembleRelease" -Label "media-search-release"
#>
[CmdletBinding()]
param(
  [string]$Task = ":app:assembleDebug",
  [string]$Label = "media-search-debug",
  [string]$CodespaceName = "media-search"
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$RemoteRepo = "/workspaces/media-search"
$ApkFlavor = if ($Task -match "[Rr]elease") { "release" } else { "debug" }
$RemoteApkDir = "$RemoteRepo/app/build/outputs/apk/$ApkFlavor"
$DistDir = Join-Path $RepoRoot "dist"

function Shq([string]$s) { "'" + ($s -replace "'", "'\''") + "'" }

function Invoke-Cs([string]$cs, [string]$cmd) {
  $out = & gh codespace ssh -c $cs -- $cmd 2>&1
  return @{ Code = $LASTEXITCODE; Text = (($out | ForEach-Object { "$_" }) -join "`n") }
}

function Send-CsFile([string]$cs, [string]$remote, [string]$local, [string]$postCmd = "") {
  $b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($local))
  $tmp = "$remote.b64tmp"
  $dir = $remote.Substring(0, $remote.LastIndexOf("/"))
  [void](Invoke-Cs $cs ("mkdir -p " + (Shq $dir) + " && : > " + (Shq $tmp)))
  $CHUNK = 12 * 1024
  for ($i = 0; $i -lt $b64.Length; $i += $CHUNK) {
    $part = $b64.Substring($i, [Math]::Min($CHUNK, $b64.Length - $i))
    [void](Invoke-Cs $cs ("printf '%s' '" + $part + "' >> " + (Shq $tmp)))
  }
  $final = "base64 -d " + (Shq $tmp) + " > " + (Shq $remote) + " && rm -f " + (Shq $tmp)
  if ($postCmd -ne "") { $final += " && " + $postCmd }
  $r = Invoke-Cs $cs $final
  if ($r.Code -ne 0) { throw "upload failed for $remote`n$($r.Text)" }
}

function Receive-CsFile([string]$cs, [string]$remote) {
  $r = Invoke-Cs $cs ("base64 -w0 " + (Shq $remote))
  if ($r.Code -ne 0) { throw "download failed for $remote`n$($r.Text)" }
  $payload = @($r.Text -split "`n" | ForEach-Object { $_.Trim() } |
    Where-Object { $_.Length -gt 64 -and $_ -match "^[A-Za-z0-9+/=]+$" } |
    Sort-Object Length -Descending | Select-Object -First 1)
  if (-not $payload) { throw "no payload returned for $remote" }
  return [Convert]::FromBase64String($payload[0])
}

# 0. find the codespace
$list = & gh codespace list --json name,state,displayName 2>&1 | Out-String | ConvertFrom-Json
$cs = @($list | Where-Object { $_.displayName -eq $CodespaceName } | Select-Object -First 1)
if (-not $cs) { $cs = @($list | Select-Object -First 1) }
if (-not $cs) { throw "No codespace found. Create one named `"$CodespaceName`" first." }
$csName = $cs[0].name
Write-Output "codespace: $csName"
Write-Output "task: $Task"

# 1. ship the whole tree, simply: wipe remote (minus build caches), upload
#    one gzip tarball, extract.
$tarLocal = Join-Path ([IO.Path]::GetTempPath()) ("media-search-ship-" + [Guid]::NewGuid().ToString("N") + ".tgz")
$tarExcludes = @("node_modules", "dist", ".git", ".gradle", "build", ".idea", ".kotlin",
  "captures", "local.properties", "edge_gallery_data.zip", "extracted", "gallery_upstream", "research")
$tarArgs = @("-czf", $tarLocal, "-C", $RepoRoot) +
  ($tarExcludes | ForEach-Object { "--exclude=$_" }) + @(".")
& tar @tarArgs 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $tarLocal)) { throw "tar bundle failed (is tar.exe on PATH?)" }
$wipeCmd = "cd " + (Shq $RemoteRepo) +
  " && find . -mindepth 1 -maxdepth 1 ! -name app ! -name .gradle -exec rm -rf {} + ; " +
  "if [ -d app ]; then find app -mindepth 1 -maxdepth 1 ! -name build -exec rm -rf {} + ; fi; true"
[void](Invoke-Cs $csName $wipeCmd)
$extract = "cd " + (Shq $RemoteRepo) + " && tar -xzf .media-search-ship.tgz && rm -f .media-search-ship.tgz"
Send-CsFile $csName "$RemoteRepo/.media-search-ship.tgz" $tarLocal $extract
Remove-Item -Force $tarLocal -ErrorAction SilentlyContinue
Write-Output "shipped full tree"

# 2. build (chmod first: fresh clones sometimes lose gradlew's exec bit)
$buildCmd = "cd " + (Shq $RemoteRepo) + " && chmod +x gradlew && ./gradlew $Task --console=plain 2>&1; echo `"__EXIT__`$?`""
$started = Get-Date
$b = Invoke-Cs $csName $buildCmd
$secs = ((Get-Date) - $started).TotalSeconds.ToString("0.0")
$lines = @($b.Text -split "`n")
$exit = $b.Code
$cut = $lines.Count
for ($i = $lines.Count - 1; $i -ge 0; $i--) {
  if ($lines[$i].Trim() -match "^__EXIT__(\d+)$") { $exit = [int]$Matches[1]; $cut = $i; break }
}
$text = @($lines[0..([Math]::Max(0, $cut - 1))] |
  Where-Object { $_ -notmatch "^\s*:\w+:\w+.* -> " } | ForEach-Object { "$_".TrimEnd() }) -join "`n"
$text = $text.Trim()
Write-Output "build exit=$exit in ${secs}s"
$errs = @($text -split "`n" | ForEach-Object { $_.Trim() } |
  Where-Object { $_ -match "^(e|w): " -or $_ -match "^\* What went wrong:|^> (?!Task )[A-Z]|error:|Exception|Caused by:" })
if ($errs.Count) { Write-Output ("--- key errors ---`n" + ($errs[0..([Math]::Min(24, $errs.Count - 1))] -join "`n") + "`n`n--- full tail ---") }
$tail = @($text -split "`n" | Select-Object -Last 50) -join "`n"
if ($tail) { Write-Output "--- output (tail) ---`n$tail" } else { Write-Output "(no output)" }
if ($exit -ne 0) { throw "BUILD FAILED - no APK downloaded." }

# 3. sign release builds (Gradle leaves them unsigned) and pull the APK back
if ($ApkFlavor -eq "release") {
  $signCmd = 'cd ' + (Shq $RemoteRepo) +
    ' && BT=$(ls -d /home/vscode/android-sdk/build-tools/* 2>/dev/null | sort -V | tail -1)' +
    ' && UNSIGNED=$(ls -1 app/build/outputs/apk/release/*-unsigned.apk 2>/dev/null | head -1)' +
    ' && [ -n "$UNSIGNED" ] && [ -n "$BT" ]' +
    ' && "$BT/zipalign" -p -f 4 "$UNSIGNED" app/build/outputs/apk/release/app-aligned.apk' +
    ' && "$BT/apksigner" sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/app-aligned.apk' +
    ' && rm -f app/build/outputs/apk/release/app-aligned.apk && echo SIGNED'
  $sign = Invoke-Cs $csName $signCmd
  if ($sign.Text -notmatch "SIGNED") { throw "Release signing failed.`n$($sign.Text)" }
  $lsPattern = Shq "$RemoteApkDir/app-release.apk"
} else {
  $lsPattern = (Shq $RemoteApkDir) + "/*.apk"
}
$ls = Invoke-Cs $csName ("ls -1 " + $lsPattern + " 2>/dev/null | head -1")
$remoteApk = @($ls.Text -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" } | Select-Object -Last 1)
if (-not $remoteApk) { throw "BUILD OK but no APK found in $RemoteApkDir" }
$bytes = Receive-CsFile $csName $remoteApk[0]
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$localApk = Join-Path $DistDir "$Label.apk"
[IO.File]::WriteAllBytes($localApk, $bytes)
Write-Output "--- result ---"
Write-Output "APK: $localApk"
Write-Output ("size: {0:N2} MB" -f ($bytes.Length / 1MB))
