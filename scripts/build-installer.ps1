param(
    [string]$PackageDirectory,
    [string]$GradleUserHome,
    [string]$OutputDirectory
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$installer = Join-Path $project 'android\installer'
$manifest = Get-Content -LiteralPath (Join-Path $project 'band\src\manifest.json') -Raw | ConvertFrom-Json
if (!$PackageDirectory) { $PackageDirectory = Join-Path $project ('artifacts\v' + $manifest.versionName) }
$source = (Resolve-Path -LiteralPath $PackageDirectory).Path
$gradleArguments = @('-p', $installer, "-PwearablePackageDir=$source",
    ':testDebugUnitTest', ':lintDebug', ':assembleDebug')
if ($GradleUserHome) {
    $gradleArguments = @('--gradle-user-home', $GradleUserHome) + $gradleArguments
}

& (Join-Path $project 'android\gradlew.bat') @gradleArguments
if ($LASTEXITCODE -ne 0) { throw 'Wearable installer build or checks failed.' }

$apkDirectory = Join-Path $installer 'build\outputs\apk\debug'
$metadata = Get-Content -LiteralPath (Join-Path $apkDirectory 'output-metadata.json') -Raw | ConvertFrom-Json
$built = $metadata.elements[0]
$apkName = $built.outputFile
if (!$apkName -or [IO.Path]::GetFileName($apkName) -ne $apkName) { throw 'Invalid installer APK output name.' }
if ($built.versionName -notmatch '^\d{1,6}\.\d{1,6}\.\d{1,6}$' -or $built.versionCode -le 0) {
    throw 'Invalid installer APK version.'
}
if (!$OutputDirectory) { $OutputDirectory = Join-Path $project ('artifacts\installer-v' + $built.versionName) }
$artifacts = (New-Item -ItemType Directory -Path $OutputDirectory -Force).FullName
if ($artifacts -eq $source) { throw 'Installer output must be separate from the input packages.' }
$outputName = 'wrist-car-control-installer.apk'
$output = Join-Path $artifacts $outputName
Copy-Item -LiteralPath (Join-Path $apkDirectory $apkName) -Destination $output -Force
$outputHash = Get-FileHash -LiteralPath $output -Algorithm SHA256
$checksumFile = Join-Path $artifacts 'SHA256SUMS.txt'
Set-Content -LiteralPath $checksumFile -Value ('{0}  {1}' -f $outputHash.Hash.ToLowerInvariant(), $outputName) -Encoding Ascii
$outputHash
