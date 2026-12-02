$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$expected = 'fdcb6171384ce7a4b0e5c5cc6dccdc8aeeadb662de8fa33a3ed534cb1ce641a4'
$exe = (Get-Item 'published/portable/NoteLS.exe').FullName
if ((Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash -ne $expected) { throw 'Unexpected Windows release' }
$data = Join-Path $env:LOCALAPPDATA 'NoteLS'
if (Test-Path -LiteralPath $data) { throw 'Expected a fresh Windows runner' }
$env:NOTELS_SMOKE_PATH = $data
$evidence = (New-Item -ItemType Directory -Force 'visual-evidence').FullName
$seed = Start-Process -FilePath $exe -ArgumentList '--smoke' -PassThru
if (-not $seed.WaitForExit(45000)) { Stop-Process -Id $seed.Id -Force; throw 'Fixture launch timed out' }
if ($seed.ExitCode -ne 0) { throw 'Could not initialize the comparison library' }
if ((Get-Content -Raw (Join-Path $data 'window-ready.txt')).Trim() -ne 'NoteLS Windows ready') { throw 'Missing application smoke result' }
Copy-Item (Join-Path $data 'window.png') (Join-Path $evidence 'board-original.png')

Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class NoteLSScreen {
    [StructLayout(LayoutKind.Sequential)]
    public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Rect bounds);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
'@

function SaveWindow([System.Diagnostics.Process] $App, [string] $Name) {
    $App.Refresh()
    if ($App.HasExited -or $App.MainWindowHandle -eq [IntPtr]::Zero) { throw 'NoteLS window disappeared' }
    $bounds = [NoteLSScreen+Rect]::new()
    if (-not [NoteLSScreen]::GetWindowRect($App.MainWindowHandle, [ref] $bounds)) { throw 'Could not get the NoteLS bounds' }
    $width = $bounds.Right - $bounds.Left
    $height = $bounds.Bottom - $bounds.Top
    if ($width -lt 600 -or $height -lt 400) { throw 'Unexpected desktop viewport' }
    $bitmap = [System.Drawing.Bitmap]::new($width, $height)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try { $graphics.CopyFromScreen($bounds.Left, $bounds.Top, 0, 0, $bitmap.Size) }
        finally { $graphics.Dispose() }
        $bitmap.Save((Join-Path $evidence "$Name.png"), [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $bitmap.Dispose() }
    return $bounds
}

$env:JAVA_TOOL_OPTIONS = '-Duser.language=ru -Duser.country=RU'
$launcher = Start-Process -FilePath $exe -PassThru
$app = $null
try {
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    while ($null -eq $app -and $watch.ElapsedMilliseconds -lt 20000) {
        $app = Get-Process -Name NoteLS -ErrorAction SilentlyContinue |
            Where-Object { $_.MainWindowTitle -eq 'NoteLS' -and 'jvm.dll' -in @($_.Modules.ModuleName) } |
            Select-Object -First 1
        if ($null -eq $app) { Start-Sleep -Milliseconds 100 }
    }
    if ($null -eq $app) { throw 'The packaged application window did not appear' }
    $null = [NoteLSScreen]::SetForegroundWindow($app.MainWindowHandle)
    Start-Sleep -Milliseconds 900
    $bounds = SaveWindow $app 'home-original'
    # The published desktop layout has fixed-width navigation and the one fixture notebook.
    if (-not [NoteLSScreen]::SetCursorPos(($bounds.Left + 120), ($bounds.Top + 436))) { throw 'Could not point to the notebook' }
    [NoteLSScreen]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero)
    [NoteLSScreen]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 500
    $null = SaveWindow $app 'after-notebook-click'
    [ordered]@{
        windowsExeSha256 = $expected
        width = $bounds.Right - $bounds.Left
        height = $bounds.Bottom - $bounds.Top
        windowPid = $app.Id
        launcherPid = $launcher.Id
    } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $evidence 'result.json') -Encoding utf8
} finally {
    if ($null -ne $app -and -not $app.HasExited) { $null = $app.CloseMainWindow() }
    if (-not $launcher.WaitForExit(20000)) { throw 'The packaged application did not close' }
}
