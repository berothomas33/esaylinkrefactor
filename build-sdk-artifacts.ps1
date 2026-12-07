<#
.SYNOPSIS
    Builds Debug + Release AARs (:sdk-aidl) and Debug + Release PAX APKs (:app),
    then copies them into ./dist/ and prints their exact paths.

.EXAMPLE
    .\build-sdk-artifacts.ps1
    .\build-sdk-artifacts.ps1 -Flavor PaxRkiPilotDev
    .\build-sdk-artifacts.ps1 -Flavor PaxProdLive -KeystoreProperties "D:\AndroidStudioProjects\momkn_card_acceptance\keystore.properties"
#>
param(
    [string]$Flavor = "PaxEnvtestDev",
    [string]$KeystoreProperties = ""
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $RepoRoot

try {
    $DebugApkTask = ":app:assemble${Flavor}Debug"
    $ReleaseApkTask = ":app:assemble${Flavor}Release"

    Write-Host "==> Building :sdk-aidl (Debug & Release AAR) and :app ($Flavor Debug & Release APK)..." -ForegroundColor Cyan
    & .\gradlew.bat :sdk-aidl:assembleDebug :sdk-aidl:assembleRelease $DebugApkTask $ReleaseApkTask
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }

    $FlavorDirName = $Flavor.Substring(0, 1).ToLower() + $Flavor.Substring(1)
    $AarDir = Join-Path $RepoRoot "sdk-aidl\build\outputs\aar"
    $DebugApkDir = Join-Path $RepoRoot "app\build\outputs\apk\$FlavorDirName\debug"
    $ReleaseApkDir = Join-Path $RepoRoot "app\build\outputs\apk\$FlavorDirName\release"

    $AarDebug = Get-ChildItem -Path $AarDir -Filter "*debug.aar" | Select-Object -First 1
    $AarRelease = Get-ChildItem -Path $AarDir -Filter "*release.aar" | Select-Object -First 1
    $ApkDebug = Get-ChildItem -Path $DebugApkDir -Filter "*.apk" | Select-Object -First 1
    $ApkRelease = Get-ChildItem -Path $ReleaseApkDir -Filter "*.apk" | Select-Object -First 1

    $DistDir = Join-Path $RepoRoot "dist"
    New-Item -ItemType Directory -Path $DistDir -Force | Out-Null

    $Artifacts = @($AarDebug, $AarRelease, $ApkDebug, $ApkRelease) | Where-Object { $_ -ne $null }
    foreach ($File in $Artifacts) {
        Copy-Item -Path $File.FullName -Destination (Join-Path $DistDir $File.Name) -Force
    }

    # Optional APK signing using momkn_card_acceptance's keystore.properties
    if (-not [string]::IsNullOrWhiteSpace($KeystoreProperties) -and (Test-Path $KeystoreProperties)) {
        Write-Host "==> Signing APKs using $KeystoreProperties..." -ForegroundColor Cyan
        $Props = @{}
        Get-Content $KeystoreProperties | ForEach-Object {
            if ($_ -match "^\s*([^#=]+?)\s*=\s*(.+?)\s*$") {
                $Props[$Matches[1].Trim()] = $Matches[2].Trim()
            }
        }
        $StoreFile = $Props["storeFile"]
        if (-not [System.IO.Path]::IsPathRooted($StoreFile)) {
            $PropsDir = Split-Path -Parent $KeystoreProperties
            $Candidate = Join-Path $PropsDir $StoreFile
            if (Test-Path $Candidate) {
                $StoreFile = $Candidate
            } else {
                $StoreFile = Join-Path (Join-Path $PropsDir "app") $StoreFile
            }
        }
        $ApkSigner = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools" -Recurse -Filter "apksigner.bat" -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
        if (-not $ApkSigner) {
            Write-Warning "apksigner.bat not found under Android SDK build-tools; skipping signing."
        } else {
            foreach ($Apk in @($ApkDebug, $ApkRelease)) {
                if ($null -eq $Apk) { continue }
                $SignedName = ($Apk.BaseName -replace "-unsigned$", "") + "-signed.apk"
                $SignedOut = Join-Path $DistDir $SignedName
                & $ApkSigner sign `
                    --ks $StoreFile `
                    --ks-key-alias $Props["keyAlias"] `
                    --ks-pass "pass:$($Props['storePassword'])" `
                    --key-pass "pass:$($Props['keyPassword'])" `
                    --out $SignedOut `
                    $Apk.FullName
                if ($LASTEXITCODE -ne 0) {
                    throw "apksigner failed for $($Apk.Name)"
                }
            }
        }
    }

    Write-Host "`n==> Generated artifacts (original build paths):" -ForegroundColor Green
    $Artifacts | Select-Object FullName, @{N = 'SizeKB'; E = { [math]::Round($_.Length / 1KB, 1) } } | Format-Table -AutoSize

    Write-Host "==> Copied to $DistDir :" -ForegroundColor Green
    Get-ChildItem -Path $DistDir -File | Select-Object FullName, @{N = 'SizeKB'; E = { [math]::Round($_.Length / 1KB, 1) } } | Format-Table -AutoSize
}
finally {
    Pop-Location
}
