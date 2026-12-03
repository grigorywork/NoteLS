param([Parameter(Mandatory)][string]$Portable, [Parameter(Mandatory)][string]$Evidence)
$ErrorActionPreference = 'Stop'
$app = Join-Path $Portable 'NoteLS.exe'
$main = @(Get-ChildItem (Join-Path $Portable 'app') -Filter 'NoteLS-Desktop-*.jar')
if ($main.Count -ne 1 -or
    (Get-FileHash $main[0].FullName -Algorithm SHA256).Hash -ne 'ef616a2c2860f6a66286c79114b23ca4b6c5d1e5bfbd44d6b5dd8af88915c721' -or
    (Get-FileHash $app -Algorithm SHA256).Hash -ne '15ae42ce535b87d8bd1e34117505d7372042bfeacee5045e620312b6ff79a213') {
    throw 'Unexpected 1.10.82 portable identity'
}
$env:NOTELS_SMOKE_PATH = Join-Path $env:RUNNER_TEMP 'notels-82-deadline-visual'
$env:NOTELS_SMOKE_THEME = 'LIGHT'
foreach ($view in @('board-drag','home')) {
    $env:NOTELS_SMOKE_VIEW = $view
    Remove-Item (Join-Path $env:NOTELS_SMOKE_PATH 'window-ready.txt') -ErrorAction SilentlyContinue
    $process = Start-Process -FilePath $app -ArgumentList '--smoke' -PassThru
    if (-not $process.WaitForExit(45000)) {
        Stop-Process -Id $process.Id -Force
        throw "The frozen Windows 1.10.82 executable timed out at $view"
    }
    $want = if ($view -eq 'home') { 'NoteLS Windows library reopened' } else { 'NoteLS Windows ready' }
    if ($process.ExitCode -ne 0 -or (Get-Content -Raw (Join-Path $env:NOTELS_SMOKE_PATH 'window-ready.txt')).Trim() -ne $want) {
        throw "The frozen Windows 1.10.82 executable failed at $view"
    }
}
New-Item -ItemType Directory -Force $Evidence | Out-Null
Copy-Item (Join-Path $env:NOTELS_SMOKE_PATH 'window.png') (Join-Path $Evidence 'deadline-on-note-card.png')
Copy-Item (Join-Path $env:NOTELS_SMOKE_PATH 'mouse-proof.txt') (Join-Path $Evidence 'mouse-proof.txt')
