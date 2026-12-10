# CleanFrame photo sync — mirrors a desktop folder onto the Fire TV stick's slideshow folder.
# Whatever images are in $Local get shown on the stick; removing one here removes it there too.
# Safe to run on a schedule: if the stick is asleep / off the network, it just exits quietly.
# If the desktop folder is EMPTY it does nothing (so it never wipes the stick to a blank background).

$ErrorActionPreference = 'SilentlyContinue'

# adb speaks UTF-8. Without this, reading `ls` output mangles emoji/unicode filenames (e.g. a "✨"
# in a wallpaper name), so the mirror can't match or delete them. Force UTF-8 both ways.
try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    $OutputEncoding = [System.Text.Encoding]::UTF8
} catch {}

$Adb    = 'C:\Users\conor\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$Stick  = '192.168.68.128:5555'
$Local  = 'C:\Users\conor\OneDrive\Desktop\Firestick Photos'
$Remote = '/sdcard/Pictures/CleanFrame'
$Exts   = @('.jpg','.jpeg','.png','.webp','.bmp')

if (-not (Test-Path $Adb))   { exit 0 }
if (-not (Test-Path $Local)) { exit 0 }

# Serialize: the 10-min task and the instant watcher can both fire at once; let only one run adb
# at a time (others wait briefly, then give up — the next run will catch any changes anyway).
$mutex = New-Object System.Threading.Mutex($false, 'Global\CleanFramePhotoSync')
try { if (-not $mutex.WaitOne([TimeSpan]::FromSeconds(90))) { exit 0 } }
catch [System.Threading.AbandonedMutexException] { }  # previous holder crashed; we own it now

# Connect (ignore output); bail out quietly if the stick isn't reachable.
& $Adb connect $Stick | Out-Null
$state = (& $Adb -s $Stick get-state) 2>$null
if ($state -ne 'device') { Write-Output "Stick not reachable - nothing to do."; exit 0 }

# Local images
$localFiles = Get-ChildItem -File -LiteralPath $Local |
    Where-Object { $Exts -contains $_.Extension.ToLower() }
$localNames = @($localFiles | ForEach-Object { $_.Name })

# Empty folder -> do nothing (don't wipe the stick).
if ($localNames.Count -eq 0) { Write-Output "Folder is empty - leaving the stick as-is."; exit 0 }

& $Adb -s $Stick shell "mkdir -p '$Remote'" | Out-Null

# Push every local image (overwrites in place; cheap if unchanged).
foreach ($f in $localFiles) {
    & $Adb -s $Stick push "$($f.FullName)" "$Remote/$($f.Name)" | Out-Null
}

# Remove remote images that are no longer in the desktop folder (true mirror).
$remoteList = & $Adb -s $Stick shell "ls -1 '$Remote'" 2>$null
foreach ($r in $remoteList) {
    $name = $r.Trim()
    if ($name -eq '') { continue }
    $ext = [System.IO.Path]::GetExtension($name).ToLower()
    if ($Exts -notcontains $ext) { continue }
    if ($localNames -notcontains $name) {
        & $Adb -s $Stick shell "rm '$Remote/$name'" | Out-Null
    }
}

Write-Output ("Synced {0} photo(s) to the Fire TV stick." -f $localNames.Count)
