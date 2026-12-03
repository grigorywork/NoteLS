param([Parameter(Mandatory)][string]$Portable, [Parameter(Mandatory)][string]$Output)

$ErrorActionPreference = 'Stop'
$exe = (Get-Item (Join-Path $Portable 'NoteLS.exe')).FullName
$jar = @(Get-ChildItem (Join-Path $Portable 'app') -Filter 'NoteLS-Desktop-*.jar')
if ($jar.Count -ne 1 -or (Get-FileHash $jar[0].FullName).Hash -ne 'ef616a2c2860f6a66286c79114b23ca4b6c5d1e5bfbd44d6b5dd8af88915c721' -or (Get-FileHash $exe).Hash -ne '15ae42ce535b87d8bd1e34117505d7372042bfeacee5045e620312b6ff79a213') {
    throw 'Unexpected verified Windows 1.10.82 package'
}
New-Item $Output -ItemType Directory -Force | Out-Null
Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
public static class NoteLsVisibleWindow {
    public class WindowInfo { public long Handle; public string Title; public string Class; public bool Visible; }
    [StructLayout(LayoutKind.Sequential)] public struct Bounds { public int Left, Top, Right, Bottom; }
    private delegate bool Visit(IntPtr window, IntPtr data);
    [DllImport("user32.dll")] private static extern bool EnumWindows(Visit visit, IntPtr data);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr window, out uint process);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] private static extern int GetWindowText(IntPtr window, StringBuilder text, int max);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] private static extern int GetClassName(IntPtr window, StringBuilder text, int max);
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Bounds bounds);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
    public static WindowInfo[] ForProcess(uint pid) {
        var result = new List<WindowInfo>();
        EnumWindows((window, data) => {
            uint owner;
            GetWindowThreadProcessId(window, out owner);
            if (owner == pid) {
                var title = new StringBuilder(256);
                var name = new StringBuilder(256);
                GetWindowText(window, title, title.Capacity);
                GetClassName(window, name, name.Capacity);
                result.Add(new WindowInfo { Handle=window.ToInt64(), Title=title.ToString(), Class=name.ToString(), Visible=IsWindowVisible(window) });
            }
            return true;
        }, IntPtr.Zero);
        return result.ToArray();
    }
}
'@

function Save-Window($Handle, $File) {
    [void] [NoteLsVisibleWindow]::SetForegroundWindow($Handle)
    $bounds = [NoteLsVisibleWindow+Bounds]::new()
    if (-not [NoteLsVisibleWindow]::GetWindowRect($Handle, [ref]$bounds)) { throw 'Window bounds unavailable' }
    $width = $bounds.Right - $bounds.Left
    $height = $bounds.Bottom - $bounds.Top
    if ($width -lt 720 -or $height -lt 440) { throw 'Main window bounds below the normal minimum' }
    $bitmap = [System.Drawing.Bitmap]::new($width, $height)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try { $graphics.CopyFromScreen($bounds.Left, $bounds.Top, 0, 0, $bitmap.Size) }
        finally { $graphics.Dispose() }
        $bitmap.Save($File, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $bitmap.Dispose() }
}

function Get-LaunchProcesses($RootId) {
    $processes = @(Get-CimInstance Win32_Process -Property ProcessId,ParentProcessId,Name)
    $ids = [Collections.Generic.HashSet[uint32]]::new()
    $pending = [Collections.Generic.Queue[uint32]]::new()
    $pending.Enqueue([uint32]$RootId)
    while ($pending.Count -gt 0) {
        $id = $pending.Dequeue()
        if ($ids.Add($id)) {
            foreach ($child in $processes.Where({ $_.ParentProcessId -eq $id })) {
                $pending.Enqueue([uint32]$child.ProcessId)
            }
        }
    }
    return $processes.Where({ $ids.Contains([uint32]$_.ProcessId) })
}

function Test-Launch($Case, $LocalData) {
    $env:LOCALAPPDATA = $LocalData
    $process = Start-Process -FilePath $exe -PassThru
    $attempt = [Diagnostics.Stopwatch]::StartNew()
    $found = $null
    $windows = @()
    $tree = @()
    try {
        while (-not $process.HasExited -and $attempt.ElapsedMilliseconds -lt 15000) {
            $tree = @(Get-LaunchProcesses $process.Id)
            $windows = @(
                foreach ($descendant in $tree) {
                    [NoteLsVisibleWindow]::ForProcess([uint32]$descendant.ProcessId) | ForEach-Object {
                        $_ | Add-Member -NotePropertyName ProcessId -NotePropertyValue $descendant.ProcessId -PassThru
                    }
                }
            )
            $found = $windows | Where-Object { $_.Class -eq 'SunAwtFrame' -and $_.Visible -and $_.Title -eq 'NoteLS' } | Select-Object -First 1
            if ($null -ne $found) { break }
            Start-Sleep -Milliseconds 80
        }
        $process.Refresh()
        $report = @{
            case = $Case
            found = $null -ne $found
            processId = $process.Id
            elapsedMs = $attempt.ElapsedMilliseconds
            exited = $process.HasExited
            mainWindowHandle = $process.MainWindowHandle.ToInt64()
            ownedWindows = $windows
            processes = @($tree | Select-Object ProcessId,ParentProcessId,Name)
        }
        if ($process.HasExited) { $report.exitCode = $process.ExitCode }
        $report | ConvertTo-Json -Depth 8 | Set-Content (Join-Path $Output "$Case.json")
        if ($null -eq $found) {
            if (-not $process.HasExited) {
                $jcmd = Join-Path $env:JAVA_HOME 'bin/jcmd.exe'
                if (Test-Path $jcmd) {
                    foreach ($descendant in $tree) {
                        $owner = $descendant.ProcessId
                        $dump = Start-Process $jcmd -ArgumentList "$owner Thread.print" -PassThru -RedirectStandardOutput (Join-Path $Output "$Case-$owner-threads.txt") -RedirectStandardError (Join-Path $Output "$Case-$owner-jcmd-error.txt")
                        if (-not $dump.WaitForExit(5000)) { Stop-Process -Id $dump.Id -Force }
                    }
                }
            }
            return $false
        }
        Start-Sleep -Milliseconds 750
        Save-Window ([IntPtr] $found.Handle) (Join-Path $Output "$Case.png")
        return $true
    } finally {
        if ($null -ne $found) {
            $child = Get-Process -Id $found.ProcessId -ErrorAction SilentlyContinue
            if ($null -ne $child -and -not $child.HasExited) {
                if (-not $child.CloseMainWindow() -or -not $child.WaitForExit(5000)) { Stop-Process -Id $child.Id -Force }
            }
        }
        foreach ($descendant in @(Get-LaunchProcesses $process.Id | Where-Object ProcessId -ne $process.Id)) {
            Stop-Process -Id $descendant.ProcessId -Force -ErrorAction SilentlyContinue
        }
        if (-not $process.HasExited) {
            if (-not $process.CloseMainWindow() -or -not $process.WaitForExit(5000)) { Stop-Process -Id $process.Id -Force }
        }
    }
}

$root = Join-Path $env:RUNNER_TEMP 'notels-normal-window-probe'
$fresh = Test-Launch 'fresh' (Join-Path $root 'fresh')
$seeded = Join-Path $root 'seeded'
$env:LOCALAPPDATA = $seeded
$env:NOTELS_SMOKE_PATH = Join-Path $seeded 'NoteLS'
$env:NOTELS_SMOKE_VIEW = 'board-drag'
$env:NOTELS_SMOKE_THEME = 'LIGHT'
$seed = Start-Process -FilePath $exe -ArgumentList '--smoke' -PassThru
if (-not $seed.WaitForExit(45000)) {
    Stop-Process -Id $seed.Id -Force
    throw 'The existing native mouse scenario did not finish'
}
if ($seed.ExitCode -ne 0) { throw 'The existing native mouse scenario failed' }
Copy-Item (Join-Path $env:NOTELS_SMOKE_PATH 'mouse-proof.txt') $Output
$reopened = Test-Launch 'reopened' $seeded
if (-not $fresh -or -not $reopened) { throw 'A normal Windows launch did not show a usable NoteLS window' }
