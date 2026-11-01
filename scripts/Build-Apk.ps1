<#
.SYNOPSIS
  Builds the Media Search Android APK on the media-search Codespace and downloads it.

.DESCRIPTION
  The Codespace is a build server only: JDK 21 + Android SDK, no emulator,
  no usable git credentials. So this script never uses git remotely. Only
  files whose size/mtime changed since the last successful sync are uploaded;
  removed files are deleted remotely. Unchanged sources keep their timestamps
  so Gradle and Kotlin incremental caches stay valid. Gradle runs there, and
  the APK comes back with `gh codespace cp`.

  Adapted from ../pomo/scripts/Build-Apk.ps1 — same sync/build/pull flow,
  different repo path, labels and research-artifact excludes.

.EXAMPLE
  .\scripts\Build-Apk.ps1
  .\scripts\Build-Apk.ps1 -Task ":app:assembleRelease" -Label "media-search-release"

.EXAMPLE
  .\scripts\Build-Apk.ps1 -FullSync

.EXAMPLE
  # Emulator build with the x86/x86_64 libraries (phone builds stay ARM-only)
  .\scripts\Build-Apk.ps1 -IncludeEmulatorAbis -Label "media-search-debug-x86"
#>
[CmdletBinding()]
param(
  [string]$Task = ":app:assembleDebug",
  [string]$Label = "media-search-debug",
  [string]$CodespaceName = "media-search",
  # Machine type the build is allowed to run on. The 2-core / 8 GB type OOM-killed the Gradle
  # daemon during release builds, so every build switches to this one first.
  [string]$CodespaceMachine = "standardLinux32gb",
  [switch]$IncludeEmulatorAbis,
  [switch]$FullSync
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
  $out = & gh codespace cp -c $cs -e $local ("remote:" + $remote) 2>&1
  if ($LASTEXITCODE -ne 0) {
    throw ("upload failed for $remote`n" + (($out | ForEach-Object { "$_" }) -join "`n"))
  }
  if ($postCmd -ne "") {
    $r = Invoke-Cs $cs $postCmd
    if ($r.Code -ne 0) { throw "remote post-command failed for $remote`n$($r.Text)" }
  }
}

function Receive-CsFile([string]$cs, [string]$remote, [string]$destPath) {
  $dir = Join-Path ([IO.Path]::GetTempPath()) ("media-search-get-" + [Guid]::NewGuid().ToString("N"))
  New-Item -ItemType Directory -Force -Path $dir | Out-Null
  try {
    $out = & gh codespace cp -c $cs -e ("remote:" + $remote) $dir 2>&1
    if ($LASTEXITCODE -ne 0) {
      throw ("download failed for $remote`n" + (($out | ForEach-Object { "$_" }) -join "`n"))
    }
    $file = Join-Path $dir (Split-Path -Leaf $remote)
    if (-not (Test-Path $file)) { throw "download produced no file for $remote" }
    # Stream the copy; ReadAllBytes on a ~240 MB APK blows up the PowerShell heap.
    Copy-Item -Force $file $destPath
  } finally {
    Remove-Item -Recurse -Force $dir -ErrorAction SilentlyContinue
  }
}

# 0. find the codespace
$list = & gh codespace list --json name,state,displayName 2>&1 | Out-String | ConvertFrom-Json
$cs = @($list | Where-Object { $_.displayName -eq $CodespaceName } | Select-Object -First 1)
if (-not $cs) { throw "No codespace named `"$CodespaceName`" found. Create or rename it first." }
$csName = $cs[0].name
Write-Output "codespace: $csName"

# 0b. always build on the 4-core / 16 GB machine. The machine type is per-codespace and can drift
#     back to the 2-core / 8 GB default, which cannot fit a release build.
$currentMachine = (& gh api "/user/codespaces/$csName" --jq ".machine.name" 2>&1 | Out-String).Trim()
if ($currentMachine -ne $CodespaceMachine) {
  Write-Output "switching codespace from $currentMachine to $CodespaceMachine"
  $editOut = & gh codespace edit -c $csName -m $CodespaceMachine 2>&1
  if ($LASTEXITCODE -ne 0) {
    throw ("could not switch the codespace to $CodespaceMachine`n" + (($editOut | ForEach-Object { "$_" }) -join "`n"))
  }
  for ($attempt = 0; $attempt -lt 60; $attempt++) {
    $state = (& gh api "/user/codespaces/$csName" --jq ".state" 2>&1 | Out-String).Trim()
    if ($state -eq "Available") { break }
    Start-Sleep -Seconds 2
  }
}
$machineLabel = (& gh api "/user/codespaces/$csName" --jq ".machine.display_name" 2>&1 | Out-String).Trim()
Write-Output "machine: $machineLabel"
Write-Output "task: $Task"

# 1. incremental sync: upload only files whose size/mtime changed since the last successful
#    sync, delete removed paths remotely, and leave every unchanged source timestamp alone. That
#    keeps Gradle and Kotlin incremental state valid instead of wiping and replacing the tree.
$SyncManifest = Join-Path $DistDir ".codespace-sync.json"
$excludeSegments = @("node_modules", "dist", ".git", ".gradle", "build", ".idea", ".kotlin",
  "captures", "extracted", "gallery_upstream", "research", "prebuilt")
$excludeFiles = @("local.properties", "edge_gallery_data.zip")

function Test-SyncExcluded([string]$RelativePath) {
  $parts = $RelativePath -split "/"
  foreach ($part in $parts) {
    if ($part -in $excludeSegments) { return $true }
  }
  return ($parts[-1] -in $excludeFiles)
}

$oldManifest = @{}
if (Test-Path -LiteralPath $SyncManifest) {
  try {
    $old = Get-Content -LiteralPath $SyncManifest -Raw | ConvertFrom-Json
    foreach ($property in $old.PSObject.Properties) { $oldManifest[$property.Name] = $property.Value }
  } catch {
    Write-Output "sync manifest was unreadable; forcing a full sync"
    $FullSync = $true
  }
}

# A recreated or externally wiped codespace has no repo tree; never trust the local manifest then.
$sentinel = Invoke-Cs $csName ("test -f " + (Shq "$RemoteRepo/settings.gradle.kts") + " && echo READY")
if ($sentinel.Text -notmatch "READY") {
  Write-Output "remote tree is missing; forcing a full sync"
  $FullSync = $true
}

$manifest = @{}
$changed = [System.Collections.Generic.List[string]]::new()
$allFiles = Get-ChildItem -LiteralPath $RepoRoot -Recurse -File -Force
foreach ($file in $allFiles) {
  $relative = [IO.Path]::GetRelativePath($RepoRoot, $file.FullName).Replace("\", "/")
  if (Test-SyncExcluded $relative) { continue }
  $stamp = "$($file.Length)|$($file.LastWriteTimeUtc.Ticks)"
  $manifest[$relative] = $stamp
  $previous = if ($oldManifest.ContainsKey($relative)) { $oldManifest[$relative] } else { $null }
  if ($FullSync -or $null -eq $previous -or $previous -ne $stamp) { $changed.Add($relative) }
}
$deleted = @($oldManifest.Keys | Where-Object { -not $manifest.ContainsKey($_) })

if ($FullSync) {
  $wipeCmd = "cd " + (Shq $RemoteRepo) +
    " && find . -mindepth 1 -maxdepth 1 ! -name app ! -name .gradle -exec rm -rf {} + ; " +
    "if [ -d app ]; then find app -mindepth 1 -maxdepth 1 ! -name build -exec rm -rf {} + ; fi; true"
  [void](Invoke-Cs $csName $wipeCmd)
  Write-Output "performing a full source sync"
}

if ($changed.Count -gt 0) {
  $tarLocal = Join-Path ([IO.Path]::GetTempPath()) ("media-search-sync-" + [Guid]::NewGuid().ToString("N") + ".tgz")
  $listFile = Join-Path ([IO.Path]::GetTempPath()) ("media-search-sync-" + [Guid]::NewGuid().ToString("N") + ".txt")
  try {
    [IO.File]::WriteAllLines($listFile, $changed, (New-Object System.Text.UTF8Encoding($false)))
    & tar -czf $tarLocal -C $RepoRoot -T $listFile 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $tarLocal)) {
      throw "tar bundle failed (is tar.exe on PATH?)"
    }
    $extract = "cd " + (Shq $RemoteRepo) + " && tar -xzf .media-search-sync.tgz && rm -f .media-search-sync.tgz"
    Send-CsFile $csName "$RemoteRepo/.media-search-sync.tgz" $tarLocal $extract
    Write-Output ("synced {0} changed file(s)" -f $changed.Count)
  } finally {
    Remove-Item -Force $tarLocal, $listFile -ErrorAction SilentlyContinue
  }
} else {
  Write-Output "no source changes to sync"
}

if ($deleted.Count -gt 0) {
  # Keep each remote command below a safe shell length.
  for ($i = 0; $i -lt $deleted.Count; $i += 150) {
    $batch = @($deleted[$i..([Math]::Min($i + 149, $deleted.Count - 1))])
    $rmArgs = ($batch | ForEach-Object { Shq $_ }) -join " "
    [void](Invoke-Cs $csName ("cd " + (Shq $RemoteRepo) + " && rm -f -- " + $rmArgs))
  }
  Write-Output ("removed {0} deleted file(s) remotely" -f $deleted.Count)
}

$manifestJson = $manifest | ConvertTo-Json -Compress
[IO.File]::WriteAllText($SyncManifest, $manifestJson, (New-Object System.Text.UTF8Encoding($false)))

# 1b. restore the shared debug keystore (kept in dist/, never committed or shipped) so every
#     codespace signs builds with the same key. Without this, a fresh codespace's random debug
#     key cannot replace a build already installed on a device.
$keystore = Join-Path $DistDir "debug.keystore"
if (Test-Path $keystore) {
  [void](Invoke-Cs $csName "mkdir -p /home/vscode/.android")
  $out = & gh codespace cp -c $csName -e $keystore "remote:/home/vscode/.android/debug.keystore" 2>&1
  if ($LASTEXITCODE -ne 0) {
    throw ("keystore upload failed`n" + (($out | ForEach-Object { "$_" }) -join "`n"))
  }
  [void](Invoke-Cs $csName "chmod 600 /home/vscode/.android/debug.keystore")
  Write-Output "restored shared debug keystore"
} else {
  Write-Output "WARNING: dist/debug.keystore missing - codespace will use its own random debug key"
}

# 2. build (chmod first: fresh clones sometimes lose gradlew's exec bit)
$extraArgs = if ($IncludeEmulatorAbis) { " -PmediaSearchIncludeEmulatorAbis=true" } else { "" }
$buildCmd = "cd " + (Shq $RemoteRepo) + " && chmod +x gradlew && ./gradlew $Task$extraArgs --console=plain 2>&1; echo `"__EXIT__`$?`""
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

# 3. make sure a signed release APK exists (this repo signs release with the debug keystore,
#    so Gradle usually signs it during packaging; only sign manually when it left one
#    unsigned), then pull the APK back
if ($ApkFlavor -eq "release") {
  $rel = "app/build/outputs/apk/release"
  $signCmd = 'cd ' + (Shq $RemoteRepo) +
    ' && UNSIGNED=$(ls -1 ' + $rel + '/*-unsigned.apk 2>/dev/null | head -1)' +
    ' && if [ -n "$UNSIGNED" ]; then BT=$(ls -d /home/vscode/android-sdk/build-tools/* 2>/dev/null | sort -V | tail -1)' +
    ' && [ -n "$BT" ]' +
    ' && "$BT/zipalign" -p -f 4 "$UNSIGNED" ' + $rel + '/app-aligned.apk' +
    ' && "$BT/apksigner" sign --ks ~/.android/debug.keystore --ks-pass pass:android --key-pass pass:android --out ' + $rel + '/app-release.apk ' + $rel + '/app-aligned.apk' +
    ' && rm -f ' + $rel + '/app-aligned.apk;' +
    ' else [ -f ' + $rel + '/app-release.apk ]; fi' +
    ' && echo SIGNED'
  $sign = Invoke-Cs $csName $signCmd
  if ($sign.Text -notmatch "SIGNED") { throw "No signed release APK after build.`n$($sign.Text)" }
  $lsPattern = Shq "$RemoteApkDir/app-release.apk"
} else {
  $lsPattern = (Shq $RemoteApkDir) + "/*.apk"
}
$ls = Invoke-Cs $csName ("ls -1 " + $lsPattern + " 2>/dev/null | head -1")
$remoteApk = @($ls.Text -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" } | Select-Object -Last 1)
if (-not $remoteApk) { throw "BUILD OK but no APK found in $RemoteApkDir" }
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$localApk = Join-Path $DistDir "$Label.apk"
Receive-CsFile $csName $remoteApk[0] $localApk
Write-Output "--- result ---"
Write-Output "APK: $localApk"
Write-Output ("size: {0:N2} MB" -f ((Get-Item $localApk).Length / 1MB))
