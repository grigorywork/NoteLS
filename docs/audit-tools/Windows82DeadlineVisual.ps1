param([Parameter(Mandatory)][string]$Portable, [Parameter(Mandatory)][string]$Evidence)
$ErrorActionPreference = 'Stop'
$app = Join-Path $Portable 'NoteLS.exe'
$main = @(Get-ChildItem (Join-Path $Portable 'app') -Filter 'NoteLS-Desktop-*.jar')
if ($main.Count -ne 1 -or
    (Get-FileHash $main[0].FullName -Algorithm SHA256).Hash -ne 'ef616a2c2860f6a66286c79114b23ca4b6c5d1e5bfbd44d6b5dd8af88915c721' -or
    (Get-FileHash $app -Algorithm SHA256).Hash -ne '15ae42ce535b87d8bd1e34117505d7372042bfeacee5045e620312b6ff79a213') {
    throw 'Unexpected 1.10.82 portable identity'
}
Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class NoteLSVisualCapture {
    [StructLayout(LayoutKind.Sequential)]
    public struct Bounds { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Bounds bounds);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
}
'@
$oldLocal = $env:LOCALAPPDATA
$oldSmokePath = $env:NOTELS_SMOKE_PATH
$oldSmokeView = $env:NOTELS_SMOKE_VIEW
$oldSmokeTheme = $env:NOTELS_SMOKE_THEME
$normal = $null
try {
    $root = Join-Path $env:RUNNER_TEMP 'notels-82-deadline-visual'
    $env:LOCALAPPDATA = $root
    $env:NOTELS_SMOKE_PATH = Join-Path $root 'NoteLS'
    $env:NOTELS_SMOKE_VIEW = 'board-drag'
    $env:NOTELS_SMOKE_THEME = 'LIGHT'
    $seed = Start-Process -FilePath $app -ArgumentList '--smoke' -PassThru
    if (-not $seed.WaitForExit(45000)) {
        Stop-Process -Id $seed.Id -Force
        throw 'The frozen candidate did not finish creating the synthetic dated task'
    }
    if ($seed.ExitCode -ne 0 -or (Get-Content (Join-Path $env:NOTELS_SMOKE_PATH 'mouse-proof.txt') -Raw) -notlike '*Today after clearing*') {
        throw 'Missing native save proof for the synthetic dated task'
    }
    $normal = Start-Process -FilePath $app -PassThru
    $deadline = [DateTime]::UtcNow.AddSeconds(15)
    do {
        if ($normal.HasExited) { throw 'The frozen candidate closed before opening the saved library' }
        $normal.Refresh()
        $handle = $normal.MainWindowHandle
        if ($handle -ne [IntPtr]::Zero) { break }
        Start-Sleep -Milliseconds 80
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($handle -eq [IntPtr]::Zero) { throw 'No native NoteLS window for the saved library' }
    [NoteLSVisualCapture]::SetForegroundWindow($handle) | Out-Null
    Start-Sleep -Milliseconds 750
    $bounds = [NoteLSVisualCapture+Bounds]::new()
    if (-not [NoteLSVisualCapture]::GetWindowRect($handle, [ref]$bounds)) { throw 'Unable to locate the native notes window' }
    $width = $bounds.Right - $bounds.Left
    $height = $bounds.Bottom - $bounds.Top
    if ($width -lt 720 -or $height -lt 440) { throw 'Unexpected notes window bounds' }
    New-Item -ItemType Directory -Force $Evidence | Out-Null
    $bitmap = [System.Drawing.Bitmap]::new($width, $height)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try { $graphics.CopyFromScreen($bounds.Left, $bounds.Top, 0, 0, $bitmap.Size) }
        finally { $graphics.Dispose() }
        $bitmap.Save((Join-Path $Evidence 'deadline-on-note-card.png'), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $bitmap.Dispose() }
    Copy-Item (Join-Path $env:NOTELS_SMOKE_PATH 'mouse-proof.txt') (Join-Path $Evidence 'mouse-proof.txt')
} finally {
    if ($null -ne $normal -and -not $normal.HasExited) {
        if (-not $normal.CloseMainWindow() -or -not $normal.WaitForExit(5000)) { Stop-Process -Id $normal.Id -Force }
    }
    $env:LOCALAPPDATA = $oldLocal
    $env:NOTELS_SMOKE_PATH = $oldSmokePath
    $env:NOTELS_SMOKE_VIEW = $oldSmokeView
    $env:NOTELS_SMOKE_THEME = $oldSmokeTheme
}
