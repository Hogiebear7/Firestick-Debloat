# CleanFrame instant photo watcher — runs in the background and syncs within a few seconds of a
# photo being added to / removed from the desktop folder. Launched at logon by a scheduled task.
#
# Uses a simple POLLING loop (checks the folder every 3s) rather than FileSystemWatcher events:
# event-action handlers get starved while a background script sleeps, so polling is far more
# reliable here. A "settle" check means a half-finished copy isn't pushed mid-write.

$Local = 'C:\Users\conor\OneDrive\Desktop\Firestick Photos'
$Sync  = 'C:\Users\conor\Firestick-Debloat\sync-photos.ps1'
$Exts  = @('.jpg','.jpeg','.png','.webp','.bmp')
$ps    = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'

if (-not (Test-Path $Local)) { New-Item -ItemType Directory -Path $Local -Force | Out-Null }

function Get-Sig {
    if (-not (Test-Path $Local)) { return '' }
    $items = Get-ChildItem -File -LiteralPath $Local -ErrorAction SilentlyContinue |
        Where-Object { $Exts -contains $_.Extension.ToLower() } |
        Sort-Object Name |
        ForEach-Object { "$($_.Name)|$($_.Length)|$($_.LastWriteTimeUtc.Ticks)" }
    return ($items -join "`n")
}

function Invoke-Sync {
    Start-Process -FilePath $ps -WindowStyle Hidden -Wait -ArgumentList @(
        '-NoProfile','-ExecutionPolicy','Bypass','-File',$Sync
    )
}

# Sync once at startup so logging in pushes the current folder state, then track changes.
Invoke-Sync
$last = Get-Sig

while ($true) {
    Start-Sleep -Seconds 3
    $cur = Get-Sig
    if ($cur -ne $last) {
        # Let writes settle: only sync once the folder looks the same two reads in a row.
        Start-Sleep -Seconds 2
        $cur2 = Get-Sig
        if ($cur2 -ne $cur) { $last = $cur2; continue }  # still changing — wait another cycle
        Invoke-Sync
        $last = Get-Sig
    }
}
