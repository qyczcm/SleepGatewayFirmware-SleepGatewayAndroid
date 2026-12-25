$ErrorActionPreference='Stop'
if (!(Get-Command idf.py -ErrorAction SilentlyContinue)) {
    . C:/Espressif/tools/Microsoft.v6.1.1.PowerShell_profile.ps1
}
$stage=Join-Path $env:TEMP ('SleepC5_'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
foreach ($name in 'main','CMakeLists.txt','partitions.csv','sdkconfig.defaults','dependencies.lock') {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $name) -Destination $stage -Recurse
}
$env:IDF_TARGET='esp32c5'
Push-Location $stage
try {
    idf.py build
    if ($LASTEXITCODE -ne 0) { throw 'ESP-IDF build failed' }
    Write-Host "Build output: $stage/build"
} finally { Pop-Location }
