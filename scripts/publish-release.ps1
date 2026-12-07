<#
.SYNOPSIS
    One-command build, package, checksum, and GitHub Release publisher for MAGEXE1000/NuvioDesktop.

.DESCRIPTION
    Windows PowerShell 5.1 compatible release pipeline for Nuvio Desktop:
      1. Resolves release tag and version (defaults to v<VERSION_NAME> from
         composeApp\Configuration\DesktopVersion.properties so the tag always
         matches AppVersionConfig.DESKTOP_VERSION_NAME and never triggers an
         infinite self-update loop).
      2. Unless -SkipBuild is passed, compiles and packages the app via Gradle
         (:composeApp:createDistributable and :composeApp:packageMsi) with
         -Pnuvio.desktop.versionName=<version> so the built binary embeds the
         exact release version.
      3. Stages Windows release outputs under releases\:
           - releases\Nuvio\ (portable directory with portable.marker)
           - releases\Nuvio-Portable-<ver>-x64.zip
           - releases\Nuvio-Installer-<ver>-x64.msi
           - releases\SHA256SUMS.txt
      4. Publishes or updates the GitHub Release on MAGEXE1000/NuvioDesktop
         via gh release create / gh release upload --clobber.

.EXAMPLE
    # Build, package, and publish matching DesktopVersion.properties (e.g. v0.1.42-alpha)
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1

.EXAMPLE
    # Build and publish a new version tag with custom title and release notes
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1 `
        -Tag "v0.1.43-alpha" `
        -Title "Nuvio Desktop v0.1.43-alpha" `
        -Notes "Fast prebuffering, smoother scrolling, and automatic updates."

.EXAMPLE
    # Publish already-built artifacts in releases\ without running Gradle
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1 `
        -Tag "v0.1.42-alpha" -SkipBuild

.EXAMPLE
    # Validate locally (packages & writes SHA256SUMS.txt without calling GitHub)
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\publish-release.ps1 -SkipBuild -DryRun
#>

[CmdletBinding()]
param(
    [Parameter(Mandatory = $false)]
    [string]$Tag = "",

    [Parameter(Mandatory = $false)]
    [string]$Title = "",

    [Parameter(Mandatory = $false)]
    [string]$Notes = "",

    [Parameter(Mandatory = $false)]
    [string]$NotesFile = "",

    [Parameter(Mandatory = $false)]
    [string]$Repo = "MAGEXE1000/NuvioDesktop",

    [Parameter(Mandatory = $false)]
    [string]$Target = "",

    [Parameter(Mandatory = $false)]
    [string]$JdkHome = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot",

    [switch]$SkipBuild,

    [switch]$Prerelease,

    [switch]$Draft,

    [switch]$DryRun,

    [switch]$AllowVersionMismatch,

    [switch]$TempStaging,

    [switch]$LocalStaging,

    [Parameter(Mandatory = $false)]
    [string]$SignPfxPath = "",

    [Parameter(Mandatory = $false)]
    [string]$SignPfxPassword = "",

    [Parameter(Mandatory = $false)]
    [string]$SignCertThumbprint = "",

    [Parameter(Mandatory = $false)]
    [string]$TimestampUrl = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Normalize-GitHubRepo {
    param([string]$Raw)
    if ([string]::IsNullOrWhiteSpace($Raw)) {
        return $null
    }
    $value = $Raw.Trim()
    $value = $value -replace '^https?://(www\.)?github\.com/', ''
    $value = $value -replace '^git@github\.com:', ''
    $value = $value -replace '\.git$', ''
    $value = $value.Trim('/')
    if ($value -match '^([A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38})/([A-Za-z0-9._-]{1,100})$') {
        $owner = $Matches[1]
        $name = $Matches[2]
        if ($name -eq '.' -or $name -eq '..') {
            return $null
        }
        return "$owner/$name"
    }
    return $null
}

function ConvertTo-JPackageVersion {
    param([string]$RawVersion)
    if ([string]::IsNullOrWhiteSpace($RawVersion)) {
        return $null
    }
    $core = ($RawVersion.Trim() -replace '^[vV]', '')
    $core = ($core -split '[-+]')[0]
    $parts = @($core.Split('.') | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($parts.Count -eq 0 -or $parts.Count -gt 3) {
        return $null
    }
    $nums = @()
    foreach ($p in $parts) {
        $parsed = 0
        if (-not [int]::TryParse($p, [ref]$parsed) -or $parsed -lt 0) {
            return $null
        }
        $nums += $parsed
    }
    while ($nums.Count -lt 3) {
        $nums += 0
    }
    if ($nums[0] -lt 1) {
        $nums[0] = 1
    }
    return ($nums -join '.')
}

function Get-DesktopVersionConfig {
    param([string]$RepoRoot)
    $propsPath = Join-Path $RepoRoot "composeApp\Configuration\DesktopVersion.properties"
    $result = @{
        VersionName = $null
        VersionCode = $null
    }
    if (-not (Test-Path -LiteralPath $propsPath -PathType Leaf)) {
        return $result
    }
    foreach ($line in Get-Content -LiteralPath $propsPath) {
        if ($line -match '^\s*VERSION_NAME\s*=\s*(.+?)\s*$') {
            $result.VersionName = $Matches[1].Trim()
        } elseif ($line -match '^\s*VERSION_CODE\s*=\s*(\d+)\s*$') {
            $result.VersionCode = [int]$Matches[1]
        }
    }
    return $result
}

function Test-ValidSemVer {
    param([string]$Version)
    if ([string]::IsNullOrWhiteSpace($Version)) {
        return $false
    }
    return ($Version -match '^\d+\.\d+\.\d+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$')
}

function Write-Utf8NoBomFile {
    param(
        [string]$Path,
        [string]$Content
    )
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Content, $utf8NoBom)
}

function Find-ExistingArtifact {
    param(
        [string]$Directory,
        [string[]]$ExactNames,
        [string[]]$GlobPatterns
    )
    foreach ($name in $ExactNames) {
        if ([string]::IsNullOrWhiteSpace($name)) {
            continue
        }
        $candidate = Join-Path $Directory $name
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return (Get-Item -LiteralPath $candidate)
        }
    }
    foreach ($pattern in $GlobPatterns) {
        $found = @(Get-ChildItem -LiteralPath $Directory -Filter $pattern -File -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTimeUtc -Descending)
        if ($found.Count -gt 0) {
            return $found[0]
        }
    }
    return $null
}

function Build-DefaultReleaseNotes {
    param(
        [string]$RepoRoot,
        [string]$ReleaseTag,
        [string]$MsiFileName,
        [string]$ZipFileName
    )
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add("## Nuvio Desktop $ReleaseTag")
    $lines.Add("")
    $lines.Add("### Windows Downloads")
    if (-not [string]::IsNullOrWhiteSpace($MsiFileName)) {
        $lines.Add("- **Installer (``$MsiFileName``)**: Standard Windows MSI installer with automatic in-app upgrades.")
    }
    if (-not [string]::IsNullOrWhiteSpace($ZipFileName)) {
        $lines.Add("- **Portable (``$ZipFileName``)**: Extract anywhere and run ``Nuvio.exe``; supports automatic in-place portable updates.")
    }
    $lines.Add("- **Checksums (``SHA256SUMS.txt``)**: Verified automatically by Nuvio before installing updates.")

    $gitCmd = Get-Command git -ErrorAction SilentlyContinue
    if ($null -ne $gitCmd) {
        $recentCommits = @(& git -C $RepoRoot log -n 10 --pretty=format:"- %s (%h)" 2>$null)
        if ($LASTEXITCODE -eq 0 -and $recentCommits.Count -gt 0) {
            $lines.Add("")
            $lines.Add("### Recent Changes")
            foreach ($commitLine in $recentCommits) {
                $lines.Add($commitLine)
            }
        }
    }
    return ($lines -join "`n")
}

function Invoke-RobocopyMirror {
    param(
        [string]$SourceDir,
        [string]$DestinationDir
    )
    if (-not (Test-Path -LiteralPath $DestinationDir -PathType Container)) {
        New-Item -ItemType Directory -Path $DestinationDir -Force | Out-Null
    }
    & robocopy.exe $SourceDir $DestinationDir /MIR /R:5 /W:1 /NFL /NDL /NP /NJH /NJS | Out-Null
    $rc = $LASTEXITCODE
    if ($rc -ge 8) {
        throw "robocopy mirror failed with exit code $rc ($SourceDir -> $DestinationDir)"
    }
}

function Find-SignTool {
    $onPath = Get-Command signtool.exe -ErrorAction SilentlyContinue
    if ($null -ne $onPath) {
        return $onPath.Source
    }
    $kitsRoot = Join-Path ${env:ProgramFiles(x86)} "Windows Kits\10\bin"
    if (Test-Path -LiteralPath $kitsRoot -PathType Container) {
        $candidates = @(Get-ChildItem -LiteralPath $kitsRoot -Recurse -Filter "signtool.exe" -File -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -match '\\x64\\signtool\.exe$' } |
            Sort-Object FullName -Descending)
        if ($candidates.Count -gt 0) {
            return $candidates[0].FullName
        }
    }
    return $null
}

function Invoke-AuthenticodeSign {
    param(
        [string]$SignToolPath,
        [string[]]$TargetFiles,
        [string]$PfxPath,
        [string]$PfxPassword,
        [string]$Thumbprint,
        [string]$TimestampServer
    )
    foreach ($file in $TargetFiles) {
        if ([string]::IsNullOrWhiteSpace($file) -or -not (Test-Path -LiteralPath $file -PathType Leaf)) {
            continue
        }
        $signArgs = @("sign", "/fd", "SHA256", "/tr", $TimestampServer, "/td", "SHA256")
        if (-not [string]::IsNullOrWhiteSpace($PfxPath)) {
            if (-not (Test-Path -LiteralPath $PfxPath -PathType Leaf)) {
                throw "Signing PFX certificate file not found: $PfxPath"
            }
            $signArgs += "/f"
            $signArgs += $PfxPath
            if (-not [string]::IsNullOrWhiteSpace($PfxPassword)) {
                $signArgs += "/p"
                $signArgs += $PfxPassword
            }
        } elseif (-not [string]::IsNullOrWhiteSpace($Thumbprint)) {
            $signArgs += "/sha1"
            $signArgs += $Thumbprint
        }
        $signArgs += $file
        Write-Host "Signing $((Split-Path -Leaf $file))..."
        & $SignToolPath @signArgs
        if ($LASTEXITCODE -ne 0) {
            throw "signtool sign failed with exit code $LASTEXITCODE for $file"
        }
        & $SignToolPath verify /pa $file | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "signtool verify failed with exit code $LASTEXITCODE for $file"
        }
    }
}

# 1. Resolve repository paths and validate target repository
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = (Resolve-Path -LiteralPath (Join-Path $scriptDir "..")).Path
$useTempStaging = $TempStaging.IsPresent -or ((-not $LocalStaging.IsPresent) -and (-not $SkipBuild.IsPresent))
$tempStagingRoot = $null
if ($useTempStaging) {
    $tempStagingRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("nuvio-release-staging-{0}" -f ([Guid]::NewGuid().ToString("N")))
    New-Item -ItemType Directory -Path $tempStagingRoot -Force | Out-Null
    $releasesDir = $tempStagingRoot
} else {
    $releasesDir = Join-Path $repoRoot "releases"
}

$normalizedRepo = Normalize-GitHubRepo -Raw $Repo
if ([string]::IsNullOrWhiteSpace($normalizedRepo)) {
    throw "Invalid -Repo '$Repo'. Expected GitHub owner/repo format (for example: MAGEXE1000/NuvioDesktop)."
}

# 2. Resolve release tag and version (preventing jpackage 1.1.x vs app 0.1.x mismatch loops)
$desktopConfig = Get-DesktopVersionConfig -RepoRoot $repoRoot
$propsVersion = $desktopConfig.VersionName

if ([string]::IsNullOrWhiteSpace($Tag)) {
    if ([string]::IsNullOrWhiteSpace($propsVersion)) {
        throw "Could not read VERSION_NAME from composeApp\Configuration\DesktopVersion.properties. Pass -Tag explicitly (for example: -Tag 'v0.1.43-alpha')."
    }
    $appVersion = ($propsVersion.Trim() -replace '^[vV]', '')
    $resolvedTag = "v$appVersion"
} else {
    $trimmedTag = $Tag.Trim()
    $appVersion = ($trimmedTag -replace '^[vV]', '')
    if ($trimmedTag -match '^[vV]') {
        $resolvedTag = "v$appVersion"
    } else {
        $resolvedTag = $trimmedTag
    }
}

if (-not (Test-ValidSemVer -Version $appVersion)) {
    throw "Tag '$resolvedTag' (version '$appVersion') is not valid SemVer (expected e.g. v0.1.42-alpha, v0.1.43-alpha, or v1.1.43)."
}

$jpackageVersion = ConvertTo-JPackageVersion -RawVersion $appVersion
if ([string]::IsNullOrWhiteSpace($jpackageVersion)) {
    throw "Could not derive jpackage packageVersion from '$appVersion'."
}

# Guard against publishing a jpackage-coerced tag (e.g. v1.1.42) for an un-rebuilt 0.1.42-alpha binary.
if ($SkipBuild.IsPresent -and -not $AllowVersionMismatch.IsPresent -and -not [string]::IsNullOrWhiteSpace($propsVersion)) {
    $normalizedProps = ($propsVersion.Trim() -replace '^[vV]', '')
    $propsJpackage = ConvertTo-JPackageVersion -RawVersion $normalizedProps
    if ($appVersion -ne $normalizedProps) {
        $extraHint = ""
        if ($appVersion -eq $propsJpackage) {
            $extraHint = " Note: '$propsJpackage' is only the Windows MSI jpackage version; the app reports '$normalizedProps'. Publishing '$resolvedTag' for a '$normalizedProps' binary causes an infinite self-update loop!"
        }
        throw "Tag '$resolvedTag' does not match DesktopVersion.properties VERSION_NAME='$normalizedProps' while -SkipBuild is set.$extraHint Either use -Tag 'v$normalizedProps', run without -SkipBuild so Gradle compiles '$appVersion' into the binary, or pass -AllowVersionMismatch if the prebuilt artifacts were explicitly compiled with -Pnuvio.desktop.versionName=$appVersion."
    }
}

$resolvedTitle = if ([string]::IsNullOrWhiteSpace($Title)) { "Nuvio Desktop $resolvedTag" } else { $Title.Trim() }

$resolvedSignPfxPath = if (-not [string]::IsNullOrWhiteSpace($SignPfxPath)) { $SignPfxPath.Trim() } else { [string]([Environment]::GetEnvironmentVariable("NUVIO_SIGN_PFX_PATH")) }
$resolvedSignPfxPassword = if (-not [string]::IsNullOrWhiteSpace($SignPfxPassword)) { $SignPfxPassword } else { [string]([Environment]::GetEnvironmentVariable("NUVIO_SIGN_PFX_PASSWORD")) }
$resolvedSignThumbprint = if (-not [string]::IsNullOrWhiteSpace($SignCertThumbprint)) { $SignCertThumbprint.Trim() } else { [string]([Environment]::GetEnvironmentVariable("NUVIO_SIGN_THUMBPRINT")) }
$envTimestamp = [string]([Environment]::GetEnvironmentVariable("NUVIO_SIGN_TIMESTAMP_URL"))
$resolvedTimestampUrl = if (-not [string]::IsNullOrWhiteSpace($TimestampUrl)) { $TimestampUrl.Trim() } elseif (-not [string]::IsNullOrWhiteSpace($envTimestamp)) { $envTimestamp.Trim() } else { "http://timestamp.digicert.com" }
$signingEnabled = (-not [string]::IsNullOrWhiteSpace($resolvedSignPfxPath)) -or (-not [string]::IsNullOrWhiteSpace($resolvedSignThumbprint))
$signToolExe = $null
if ($signingEnabled) {
    $signToolExe = Find-SignTool
    if ([string]::IsNullOrWhiteSpace($signToolExe)) {
        throw "Authenticode signing was requested, but signtool.exe was not found on PATH or in Windows Kits 10."
    }
}

Write-Host "=== Nuvio Desktop Release Pipeline ==="
Write-Host "  Repository      : $normalizedRepo"
Write-Host "  Tag             : $resolvedTag"
Write-Host "  App Version     : $appVersion (jpackage MSI version: $jpackageVersion)"
Write-Host "  Title           : $resolvedTitle"
Write-Host "  SkipBuild       : $($SkipBuild.IsPresent)"
Write-Host "  Prerelease      : $($Prerelease.IsPresent)"
Write-Host "  Draft           : $($Draft.IsPresent)"
Write-Host "  DryRun          : $($DryRun.IsPresent)"
Write-Host "  TempStaging     : $useTempStaging"
Write-Host "  CodeSigning     : $(if ($signingEnabled) { "enabled ($signToolExe)" } else { 'disabled (unsigned)' })"
Write-Host "  StagingDir      : $releasesDir"
Write-Host ""

try {
if (-not (Test-Path -LiteralPath $releasesDir -PathType Container)) {
    New-Item -ItemType Directory -Path $releasesDir -Force | Out-Null
}

$targetPortableDir = Join-Path $releasesDir "Nuvio"
$targetZipPath = Join-Path $releasesDir "Nuvio-Portable-$appVersion-x64.zip"
$targetMsiPath = Join-Path $releasesDir "Nuvio-Installer-$appVersion-x64.msi"

# 3. Build and package (unless -SkipBuild)
$msiFile = $null
$zipFile = $null

if (-not $SkipBuild.IsPresent) {
    $gradlewPath = Join-Path $repoRoot "gradlew.bat"
    if (-not (Test-Path -LiteralPath $gradlewPath -PathType Leaf)) {
        throw "Gradle wrapper not found at $gradlewPath"
    }

    $previousJavaHome = $env:JAVA_HOME
    $previousPath = $env:PATH
    try {
        if (-not [string]::IsNullOrWhiteSpace($JdkHome) -and (Test-Path -LiteralPath $JdkHome -PathType Container)) {
            $env:JAVA_HOME = $JdkHome
            $env:PATH = (Join-Path $JdkHome "bin") + ";" + $env:PATH
            Write-Host "Using JDK: $JdkHome"
        } elseif (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
            Write-Host "Using JAVA_HOME: $($env:JAVA_HOME)"
        }

        $rustManifest = Join-Path $repoRoot "native-rust\nuvio_player_bridge\Cargo.toml"
        $cargoCmd = Get-Command cargo -ErrorAction SilentlyContinue
        if ((Test-Path -LiteralPath $rustManifest -PathType Leaf) -and ($null -ne $cargoCmd)) {
            Write-Host "Building native Rust player bridge (cargo build --release)..."
            & cargo build --release --manifest-path $rustManifest
            if ($LASTEXITCODE -ne 0) {
                throw "Rust player bridge build failed with exit code $LASTEXITCODE"
            }
            $rustDll = Join-Path $repoRoot "native-rust\nuvio_player_bridge\target\release\nuvio_player_bridge.dll"
            $nativeOutDir = Join-Path $repoRoot "composeApp\build\native\windows"
            New-Item -ItemType Directory -Path $nativeOutDir -Force | Out-Null
            Copy-Item -LiteralPath $rustDll -Destination (Join-Path $nativeOutDir "player_bridge.dll") -Force
            Copy-Item -LiteralPath $rustDll -Destination (Join-Path $nativeOutDir "nuvio_player_bridge.dll") -Force
        }

        $rustCoreManifest = Join-Path $repoRoot "native-rust\nuvio_rust_core\Cargo.toml"
        if ((Test-Path -LiteralPath $rustCoreManifest -PathType Leaf) -and ($null -ne $cargoCmd)) {
            Write-Host "Building native Rust core (cargo build --release)..."
            & cargo build --release --manifest-path $rustCoreManifest
            if ($LASTEXITCODE -ne 0) {
                throw "Rust core build failed with exit code $LASTEXITCODE"
            }
            $rustCoreDll = Join-Path $repoRoot "native-rust\nuvio_rust_core\target\release\nuvio_rust_core.dll"
            $runtimeOutDir = Join-Path $repoRoot "composeApp\src\desktopMain\native\windows\runtime"
            New-Item -ItemType Directory -Path $runtimeOutDir -Force | Out-Null
            Copy-Item -LiteralPath $rustCoreDll -Destination (Join-Path $runtimeOutDir "nuvio_rust_core.dll") -Force
        }

        $gradleArgs = @(
            ":composeApp:createDistributable",
            ":composeApp:packageMsi",
            "--no-daemon",
            "--max-workers=1",
            "-Pkotlin.compiler.execution.strategy=in-process",
            "-Dorg.gradle.jvmargs=-Xmx3g -XX:MaxMetaspaceSize=896m",
            "-Pnuvio.desktop.versionName=$appVersion",
            "--console=plain"
        )
        Write-Host "Running Gradle build (:composeApp:createDistributable :composeApp:packageMsi)..."
        Push-Location $repoRoot
        try {
            & $gradlewPath @gradleArgs
            if ($LASTEXITCODE -ne 0) {
                throw "Gradle build failed with exit code $LASTEXITCODE"
            }
        } finally {
            Pop-Location
        }
    } finally {
        if ([string]::IsNullOrWhiteSpace($previousJavaHome)) {
            Remove-Item Env:JAVA_HOME -ErrorAction SilentlyContinue
        } else {
            $env:JAVA_HOME = $previousJavaHome
        }
        $env:PATH = $previousPath
    }

    # 3a. Stage portable directory releases\Nuvio
    $builtAppDir = Join-Path $repoRoot "composeApp\build\compose\binaries\main\app\Nuvio"
    if (-not (Test-Path -LiteralPath $builtAppDir -PathType Container)) {
        throw "Expected Gradle distributable directory not found: $builtAppDir"
    }
    Write-Host ""
    Write-Host "Staging portable directory -> $targetPortableDir"
    Invoke-RobocopyMirror -SourceDir $builtAppDir -DestinationDir $targetPortableDir

    $portableMarkerPath = Join-Path $targetPortableDir "portable.marker"
    Write-Utf8NoBomFile -Path $portableMarkerPath -Content "Nuvio Desktop Portable ($appVersion)`n"

    if ($signingEnabled) {
        $portableBinaryTargets = New-Object System.Collections.Generic.List[string]
        $portableExe = Join-Path $targetPortableDir "Nuvio.exe"
        if (Test-Path -LiteralPath $portableExe -PathType Leaf) {
            $portableBinaryTargets.Add($portableExe)
        }
        $nativeDllNames = @("player_bridge.dll", "nuvio_player_bridge.dll", "nuvio_rust_core.dll", "nuvio_addon_webview.dll", "nuvio_engine.dll")
        foreach ($dllName in $nativeDllNames) {
            $foundDlls = @(Get-ChildItem -LiteralPath $targetPortableDir -Recurse -Filter $dllName -File -ErrorAction SilentlyContinue)
            foreach ($dllItem in $foundDlls) {
                $portableBinaryTargets.Add($dllItem.FullName)
            }
        }
        Invoke-AuthenticodeSign `
            -SignToolPath $signToolExe `
            -TargetFiles $portableBinaryTargets.ToArray() `
            -PfxPath $resolvedSignPfxPath `
            -PfxPassword $resolvedSignPfxPassword `
            -Thumbprint $resolvedSignThumbprint `
            -TimestampServer $resolvedTimestampUrl
    }

    # 3b. Package releases\Nuvio-Portable-<ver>-x64.zip (wrapping Nuvio\ as root folder)
    Write-Host "Packaging portable ZIP -> $targetZipPath"
    if (Test-Path -LiteralPath $targetZipPath -PathType Leaf) {
        Remove-Item -LiteralPath $targetZipPath -Force
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [System.IO.Compression.ZipFile]::CreateFromDirectory(
        $targetPortableDir,
        $targetZipPath,
        [System.IO.Compression.CompressionLevel]::Optimal,
        $true
    )
    $zipFile = Get-Item -LiteralPath $targetZipPath

    # 3c. Copy built MSI -> releases\Nuvio-Installer-<ver>-x64.msi
    $msiOutputDir = Join-Path $repoRoot "composeApp\build\compose\binaries\main\msi"
    $builtMsi = Find-ExistingArtifact -Directory $msiOutputDir `
        -ExactNames @(
            "Nuvio-Windows-x64-$appVersion.msi",
            "Nuvio-$jpackageVersion.msi"
        ) `
        -GlobPatterns @("*.msi")
    if ($null -eq $builtMsi) {
        throw "Expected built MSI not found in $msiOutputDir"
    }
    Write-Host "Packaging MSI installer -> $targetMsiPath"
    Copy-Item -LiteralPath $builtMsi.FullName -Destination $targetMsiPath -Force
    $msiFile = Get-Item -LiteralPath $targetMsiPath
    if ($signingEnabled) {
        Invoke-AuthenticodeSign `
            -SignToolPath $signToolExe `
            -TargetFiles @($msiFile.FullName) `
            -PfxPath $resolvedSignPfxPath `
            -PfxPassword $resolvedSignPfxPassword `
            -Thumbprint $resolvedSignThumbprint `
            -TimestampServer $resolvedTimestampUrl
        $msiFile = Get-Item -LiteralPath $targetMsiPath
    }
} else {
    Write-Host "Skipping Gradle build (-SkipBuild). Locating release artifacts in $releasesDir..."
    $msiCandidates = @("Nuvio-Installer-$appVersion-x64.msi", "Nuvio-Windows-x64-$appVersion.msi")
    $zipCandidates = @("Nuvio-Portable-$appVersion-x64.zip")
    if ($jpackageVersion -ne $appVersion) {
        $msiCandidates += "Nuvio-Installer-$jpackageVersion-x64.msi"
        $msiCandidates += "Nuvio-Windows-x64-$jpackageVersion.msi"
        $zipCandidates += "Nuvio-Portable-$jpackageVersion-x64.zip"
    }
    $msiFile = Find-ExistingArtifact -Directory $releasesDir -ExactNames $msiCandidates -GlobPatterns @("Nuvio-Installer-*-x64.msi", "Nuvio-Windows-x64-*.msi", "*.msi")
    $zipFile = Find-ExistingArtifact -Directory $releasesDir -ExactNames $zipCandidates -GlobPatterns @("Nuvio-Portable-*-x64.zip", "Nuvio-Portable-*.zip")
}

$assetsToHash = New-Object System.Collections.Generic.List[System.IO.FileInfo]
if ($null -ne $msiFile) {
    $assetsToHash.Add($msiFile)
} else {
    Write-Warning "No MSI installer found in $releasesDir (expected Nuvio-Installer-$appVersion-x64.msi)."
}
if ($null -ne $zipFile) {
    $assetsToHash.Add($zipFile)
} else {
    Write-Warning "No Portable ZIP found in $releasesDir (expected Nuvio-Portable-$appVersion-x64.zip)."
}
if ($assetsToHash.Count -eq 0) {
    throw "No release artifacts found in $releasesDir. Run without -SkipBuild first."
}
if ($SkipBuild.IsPresent -and $signingEnabled -and ($null -ne $msiFile)) {
    Invoke-AuthenticodeSign `
        -SignToolPath $signToolExe `
        -TargetFiles @($msiFile.FullName) `
        -PfxPath $resolvedSignPfxPath `
        -PfxPassword $resolvedSignPfxPassword `
        -Thumbprint $resolvedSignThumbprint `
        -TimestampServer $resolvedTimestampUrl
    $msiFile = Get-Item -LiteralPath $msiFile.FullName
}

# 4. Generate releases\SHA256SUMS.txt (standard GNU sha256sum format, UTF-8 without BOM)
$checksumsPath = Join-Path $releasesDir "SHA256SUMS.txt"
$checksumLines = New-Object System.Collections.Generic.List[string]
Write-Host ""
Write-Host "Generating ${checksumsPath}:"
foreach ($asset in $assetsToHash) {
    $hash = (Get-FileHash -LiteralPath $asset.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    $sizeMb = [Math]::Round($asset.Length / 1MB, 2)
    $checksumLines.Add("$hash  $($asset.Name)")
    Write-Host ("  {0}  {1} ({2} MB)" -f $hash, $asset.Name, $sizeMb)
}
Write-Utf8NoBomFile -Path $checksumsPath -Content (($checksumLines -join "`n") + "`n")
$checksumsFile = Get-Item -LiteralPath $checksumsPath

$uploadAssets = New-Object System.Collections.Generic.List[System.IO.FileInfo]
foreach ($asset in $assetsToHash) {
    $uploadAssets.Add($asset)
}
$uploadAssets.Add($checksumsFile)

# 5. Prepare release notes
$resolvedNotes = ""
if (-not [string]::IsNullOrWhiteSpace($NotesFile)) {
    if (-not (Test-Path -LiteralPath $NotesFile -PathType Leaf)) {
        throw "Notes file not found: $NotesFile"
    }
    $resolvedNotes = Get-Content -LiteralPath $NotesFile -Raw -Encoding UTF8
} elseif (-not [string]::IsNullOrWhiteSpace($Notes)) {
    $resolvedNotes = $Notes
} else {
    $msiName = if ($null -ne $msiFile) { $msiFile.Name } else { "" }
    $zipName = if ($null -ne $zipFile) { $zipFile.Name } else { "" }
    $resolvedNotes = Build-DefaultReleaseNotes -RepoRoot $repoRoot -ReleaseTag $resolvedTag -MsiFileName $msiName -ZipFileName $zipName
}

Write-Host ""
Write-Host "Release summary:"
Write-Host "  Repository : $normalizedRepo"
Write-Host "  Tag        : $resolvedTag"
Write-Host "  Title      : $resolvedTitle"
Write-Host "  Prerelease : $($Prerelease.IsPresent)"
Write-Host "  Draft      : $($Draft.IsPresent)"
Write-Host "  Assets     : $((@($uploadAssets | ForEach-Object { $_.Name })) -join ', ')"

if ($DryRun.IsPresent) {
    Write-Host ""
    Write-Host "[DryRun] Skipped GitHub Release publish. SHA256SUMS.txt was generated locally."
    exit 0
}

# 6. Verify GitHub CLI authentication and publish/update release
$ghCmd = Get-Command gh -ErrorAction SilentlyContinue
if ($null -eq $ghCmd) {
    throw "GitHub CLI (gh) is not installed or not on PATH. Install gh and run 'gh auth login'."
}
$prevErrorAction = $ErrorActionPreference
$ErrorActionPreference = "Continue"
try {
    & gh auth status 2>&1 | Out-Null
    $authExit = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $prevErrorAction
}
if ($authExit -ne 0) {
    throw "GitHub CLI (gh) is not authenticated. Run 'gh auth login' first."
}

$tempNotesPath = Join-Path ([System.IO.Path]::GetTempPath()) ("nuvio-release-notes-{0}.md" -f ([Guid]::NewGuid().ToString("N")))
try {
    Write-Utf8NoBomFile -Path $tempNotesPath -Content $resolvedNotes

    $releaseExists = $false
    $prevErrorAction = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & gh release view $resolvedTag --repo $normalizedRepo 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $releaseExists = $true
        }
    } finally {
        $ErrorActionPreference = $prevErrorAction
    }

    if ($releaseExists) {
        Write-Host ""
        Write-Host "Release $resolvedTag already exists on $normalizedRepo — updating metadata and uploading assets (--clobber)..."
        $editArgs = @("release", "edit", $resolvedTag, "--repo", $normalizedRepo, "--title", $resolvedTitle, "--notes-file", $tempNotesPath)
        if ($Prerelease.IsPresent) {
            $editArgs += "--prerelease"
        } else {
            $editArgs += "--prerelease=false"
        }
        if ($Draft.IsPresent) {
            $editArgs += "--draft"
        } else {
            $editArgs += "--draft=false"
        }
        & gh @editArgs
        if ($LASTEXITCODE -ne 0) {
            throw "gh release edit failed with exit code $LASTEXITCODE"
        }

        foreach ($asset in $uploadAssets) {
            Write-Host "  Uploading $($asset.Name)..."
            & gh release upload $resolvedTag --repo $normalizedRepo --clobber $asset.FullName
            if ($LASTEXITCODE -ne 0) {
                throw "gh release upload failed for $($asset.Name) with exit code $LASTEXITCODE"
            }
        }
    } else {
        Write-Host ""
        Write-Host "Creating GitHub Release $resolvedTag on $normalizedRepo (draft first for sequential asset uploads)..."
        $createArgs = @("release", "create", $resolvedTag, "--repo", $normalizedRepo, "--draft", "--title", $resolvedTitle, "--notes-file", $tempNotesPath)
        if (-not [string]::IsNullOrWhiteSpace($Target)) {
            $createArgs += "--target"
            $createArgs += $Target.Trim()
        }
        if ($Prerelease.IsPresent) {
            $createArgs += "--prerelease"
        }
        & gh @createArgs
        if ($LASTEXITCODE -ne 0) {
            throw "gh release create failed with exit code $LASTEXITCODE"
        }

        foreach ($asset in $uploadAssets) {
            Write-Host "  Uploading $($asset.Name)..."
            & gh release upload $resolvedTag --repo $normalizedRepo --clobber $asset.FullName
            if ($LASTEXITCODE -ne 0) {
                throw "gh release upload failed for $($asset.Name) with exit code $LASTEXITCODE"
            }
        }

        if (-not $Draft.IsPresent) {
            Write-Host "Finalizing release $resolvedTag (publishing draft)..."
            $publishArgs = @("release", "edit", $resolvedTag, "--repo", $normalizedRepo, "--draft=false")
            if (-not $Prerelease.IsPresent) {
                $publishArgs += "--latest"
            }
            & gh @publishArgs
            if ($LASTEXITCODE -ne 0) {
                throw "gh release edit finalize failed with exit code $LASTEXITCODE"
            }
        }
    }
} finally {
    if (Test-Path -LiteralPath $tempNotesPath -PathType Leaf) {
        Remove-Item -LiteralPath $tempNotesPath -Force -ErrorAction SilentlyContinue
    }
}

Write-Host ""
Write-Host "Published successfully: https://github.com/$normalizedRepo/releases/tag/$resolvedTag"
Write-Host "In-app updater clients pointing to '$normalizedRepo' will automatically detect $resolvedTag."
} finally {
    if (-not [string]::IsNullOrWhiteSpace($tempStagingRoot) -and (Test-Path -LiteralPath $tempStagingRoot -PathType Container)) {
        Write-Host "Cleaning up temporary staging directory $tempStagingRoot..."
        Remove-Item -LiteralPath $tempStagingRoot -Recurse -Force -ErrorAction SilentlyContinue
    }
}
