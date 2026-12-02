[CmdletBinding()]
param([ValidateSet('1.10.77', '1.10.78')][string] $Version = '1.10.77')

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$exe = (Get-Item 'published/portable/NoteLS.exe').FullName
$expected = if ($Version -eq '1.10.78') { 'ed0e6eee4a87efd307ba92decf67287409b76a6bb82b9db97d62cf23ce17a9be' }
    else { 'e523f7c1a6e651d691729aa40a0cc7a2bcdf61ddb6b93fdcd0e4fd3304f6ae2c' }
if ((Get-FileHash -LiteralPath $exe -Algorithm SHA256).Hash -ne $expected) { throw 'Unexpected Windows release' }
$core = @(Get-ChildItem 'published/portable/app/NoteLS-Desktop-*.jar' -File)
if ($core.Count -ne 1) { throw 'Expected one Windows application JAR' }
$coreSha = (Get-FileHash -LiteralPath $core[0].FullName -Algorithm SHA256).Hash.ToLowerInvariant()
if ($Version -eq '1.10.78' -and $coreSha -ne '066cd7d2c0391212dec5e1060432a39fb65c4d0e7801f7f43cf0598692c3079f') {
    throw 'Unexpected Windows application JAR'
}
$data = Join-Path $env:LOCALAPPDATA 'NoteLS'
if (Test-Path -LiteralPath $data) { throw 'Expected a fresh Windows runner' }
$env:NOTELS_SMOKE_PATH = $data
$evidence = (New-Item -ItemType Directory -Force 'motion-evidence').FullName

Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class NoteLSNativeMotion {
    [StructLayout(LayoutKind.Sequential)]
    public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Rect bounds);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extra);
}
'@

function SmokeCheck([string] $View, [string] $ExpectedState) {
    $env:NOTELS_SMOKE_VIEW = $View
    $process = Start-Process -FilePath $exe -ArgumentList '--smoke' -PassThru
    if (-not $process.WaitForExit(45000)) { Stop-Process -Id $process.Id -Force; throw "Fixture launch timed out ($View)" }
    if ($process.ExitCode -ne 0) { throw "Fixture failed ($View)" }
    if ((Get-Content -Raw (Join-Path $data 'window-ready.txt')).Trim() -ne $ExpectedState) {
        throw "Unexpected fixture state ($View)"
    }
}

function Click([int] $X, [int] $Y) {
    if (-not [NoteLSNativeMotion]::SetCursorPos($bounds.Left + $X, $bounds.Top + $Y)) { throw 'Could not move the mouse' }
    [NoteLSNativeMotion]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero)
    [NoteLSNativeMotion]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero)
}

function Capture([string] $Name, [int] $X, [int] $Y, [int] $Width, [int] $Height) {
    $bitmap = [System.Drawing.Bitmap]::new($Width, $Height)
    try {
        $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
        try { $graphics.CopyFromScreen($bounds.Left + $X, $bounds.Top + $Y, 0, 0, $bitmap.Size) }
        finally { $graphics.Dispose() }
        $file = Join-Path $evidence "$Name.png"
        $bitmap.Save($file, [System.Drawing.Imaging.ImageFormat]::Png)
        return (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
    } finally { $bitmap.Dispose() }
}

function CaptureExpansion([string] $Mode) {
    $before = Capture "$Mode-before" 0 0 $width $height
    $start = Capture "$Mode-collapsed" 40 251 230 395
    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    Click 140 217
    $frames = [System.Collections.Generic.List[object]]::new()
    for ($index = 0; $index -lt 14; $index++) {
        $ms = $timer.Elapsed.TotalMilliseconds
        $hash = Capture "$Mode-frame-$index" 40 251 230 395
        $frames.Add([ordered]@{ index = $index; elapsedMs = $ms; sha256 = $hash })
        Start-Sleep -Milliseconds 12
    }
    Start-Sleep -Milliseconds 420
    $end = Capture "$Mode-expanded" 40 251 230 395
    $after = Capture "$Mode-after" 0 0 $width $height
    if ($start -eq $end -or $before -eq $after) { throw "Appearance did not expand ($Mode)" }
    return [ordered]@{ mode = $Mode; initialSha256 = $start; stableSha256 = $end; frames = @($frames.ToArray()) }
}

SmokeCheck 'home' 'NoteLS Windows ready'
$env:JAVA_TOOL_OPTIONS = '-Duser.language=ru -Duser.country=RU'
$launcher = Start-Process -FilePath $exe -PassThru
$app = $null
try {
    $timeout = [System.Diagnostics.Stopwatch]::StartNew()
    while ($null -eq $app -and $timeout.ElapsedMilliseconds -lt 20000) {
        $app = Get-Process -Name NoteLS -ErrorAction SilentlyContinue |
            Where-Object { $_.MainWindowTitle -eq 'NoteLS' -and 'jvm.dll' -in @($_.Modules.ModuleName) } |
            Select-Object -First 1
        if ($null -eq $app) { Start-Sleep -Milliseconds 100 }
    }
    if ($null -eq $app) { throw 'The packaged application window did not appear' }
    $null = $app.Handle
    $null = [NoteLSNativeMotion]::SetForegroundWindow($app.MainWindowHandle)
    Start-Sleep -Milliseconds 900
    $bounds = [NoteLSNativeMotion+Rect]::new()
    if (-not [NoteLSNativeMotion]::GetWindowRect($app.MainWindowHandle, [ref] $bounds)) { throw 'Could not get the NoteLS bounds' }
    $width = $bounds.Right - $bounds.Left
    $height = $bounds.Bottom - $bounds.Top
    if ($width -lt 720 -or $height -lt 675) { throw 'Unexpected desktop viewport' }
    Click ($width - 36) 62
    Start-Sleep -Milliseconds 350
    $null = Capture 'home-menu' 0 0 $width $height
    Click ($width - 86) 158
    Start-Sleep -Milliseconds 500
    $enabled = CaptureExpansion 'enabled'
    Click ($width - 64) 269
    Start-Sleep -Milliseconds 400
    Click 140 217
    Start-Sleep -Milliseconds 400
    $disabled = CaptureExpansion 'disabled'
    $os = (Get-CimInstance Win32_OperatingSystem).Caption
    [ordered]@{ version = $Version; executableSha256 = $expected; coreSha256 = $coreSha; operatingSystem = $os; width = $width; height = $height;
        enabled = $enabled; disabled = $disabled } | ConvertTo-Json -Depth 8 |
        Set-Content -LiteralPath (Join-Path $evidence 'result.json') -Encoding utf8
} finally {
    if ($null -ne $app -and -not $app.HasExited) { $null = $app.CloseMainWindow() }
    if (-not $launcher.WaitForExit(20000)) { throw 'The packaged application did not close' }
}
if ($launcher.ExitCode -ne 0 -or $app.ExitCode -ne 0) { throw 'The native launch failed' }
SmokeCheck 'settings-reopen' 'NoteLS Windows library reopened'
