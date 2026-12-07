<#
.SYNOPSIS
    Package, sign, and sideload Nuvio Tizen TV onto Samsung UN43TU8000FXZX via Wi-Fi (SDB / Tizen CLI).

.DESCRIPTION
    Prerequisites on Samsung UN43TU8000FXZX:
      1. Open Apps on your TV -> press 1 2 3 4 5 on the remote -> turn Developer Mode ON.
      2. Enter this PC's IPv4 address -> OK -> reboot the TV.
      3. Run: powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\deploy-to-tv.ps1 -TvIp 192.168.x.x
#>

[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$TvIp,

    [Parameter(Mandatory = $false)]
    [string]$CertProfile = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$distDir = Join-Path $scriptDir "dist"
$signedOutDir = Join-Path $scriptDir "dist-wgt"

if (-not (Test-Path -LiteralPath $distDir -PathType Container)) {
    throw "dist/ folder missing. Run 'pnpm run build' inside tizenApp first."
}

function Find-TizenTool {
    param([string]$ExeName)
    $cmd = Get-Command $ExeName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        "C:\tizen-studio\tools\ide\bin\$ExeName",
        "C:\tizen-studio\tools\$ExeName",
        "$env:LOCALAPPDATA\tizen-studio\tools\ide\bin\$ExeName",
        "$env:LOCALAPPDATA\tizen-studio\tools\$ExeName"
    )
    foreach ($c in $candidates) {
        if (Test-Path -LiteralPath $c -PathType Leaf) { return $c }
    }
    return $null
}

$sdb = Find-TizenTool -ExeName "sdb.exe"
$tizenCli = Find-TizenTool -ExeName "tizen.bat"

if (-not $sdb -or -not $tizenCli) {
    Write-Host ""
    Write-Host "Samsung Tizen Studio CLI tools (sdb.exe / tizen.bat) were not found on this PC." -ForegroundColor Yellow
    Write-Host "Unsigned .wgt archive is already built at: $signedOutDir\NuvioTV.wgt"
    Write-Host ""
    Write-Host "To sign & push directly to your UN43TU8000FXZX:"
    Write-Host "  1. Install Tizen Studio CLI (or Certificate Manager + SDB) into C:\tizen-studio"
    Write-Host "  2. Create a Samsung TV distributor certificate profile for your TV DUID in Certificate Manager"
    Write-Host "  3. Re-run: .\deploy-to-tv.ps1 -TvIp $TvIp"
    Write-Host ""
    Write-Host "Alternative: load $scriptDir\dist via TizenBrew if you already have TizenBrew installed on your TV."
    exit 1
}

Write-Host "Connecting to Samsung TV at ${TvIp}:26101..."
& $sdb connect "${TvIp}:26101"
if ($LASTEXITCODE -ne 0) {
    throw "sdb connect failed. Ensure Developer Mode is ON on TV with this PC's IP and TV was rebooted."
}

$devices = (& $sdb devices) -join "`n"
Write-Host $devices

$packageArgs = @("package", "-t", "wgt", "--", $distDir)
if (-not [string]::IsNullOrWhiteSpace($CertProfile)) {
    $packageArgs = @("package", "-t", "wgt", "-s", $CertProfile, "--", $distDir)
}

Write-Host "Signing & packaging Tizen widget..."
Push-Location $signedOutDir
try {
    & $tizenCli @packageArgs
    if ($LASTEXITCODE -ne 0) {
        throw "tizen package failed (exit $LASTEXITCODE). Pass -CertProfile <YourProfileName> if needed."
    }
} finally {
    Pop-Location
}

$signedWgt = Get-ChildItem -LiteralPath $signedOutDir -Filter "*.wgt" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $signedWgt) {
    throw "Signed .wgt not found in $signedOutDir"
}

Write-Host "Installing $($signedWgt.Name) onto TV..."
& $sdb install $signedWgt.FullName
if ($LASTEXITCODE -ne 0) {
    throw "sdb install failed (exit $LASTEXITCODE)."
}

Write-Host "Launching Nuvio TV..."
& $sdb shell 0 was_install NuvioTV001.NuvioTV 2>$null | Out-Null
& $tizenCli run -p NuvioTV001.NuvioTV
Write-Host "Done! Nuvio should now be running on your Samsung UN43TU8000FXZX." -ForegroundColor Green
