# Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
# This source file is part of the Cangjie project, licensed under Apache-2.0
# with Runtime Library Exception.
#
# See https://cangjie-lang.cn/pages/LICENSE for license information.

<#
.SYNOPSIS
Offline regression test for the verifyDevEcoBundle task (DE-SEC-08).

.DESCRIPTION
Creates two DevEco bundle archives with an identical entry layout but different content, serves
them through a file:// Ivy repository and drives the real root build with --offline. Every
scenario checks that the trusted SHA-256 is verified before the archive reaches zipTree or an
extracted copy is reused from the up-to-date check / configuration cache. Gradle never stores the
Sync task in the build cache (Sync is @DisableCachingByDefault in Gradle 9.x), so a missing
extraction is re-unpacked, and the scenario asserts that this happens only after verification.

The trusted digests are fixed per run: they are computed once for each archive and then passed
explicitively, so a scenario that expects archive A while archive B is in place must fail.

Requires JAVA_HOME / java to be configured for gradlew.bat. Nothing is downloaded; the test uses
a throw-away version number so the real DevEco artifact cache is never touched.
#>
param(
    [string]$Version = '0.0.0-offline-test'
)

$ErrorActionPreference = 'Continue'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$gradlew = Join-Path $repoRoot 'gradlew.bat'
$workDir = Join-Path ([System.IO.Path]::GetTempPath()) ('cj-deveco-digest-test-' + [guid]::NewGuid().ToString('N'))
$archiveA = Join-Path (Join-Path (Join-Path $workDir 'DevecoPluginsBuild') $Version) 'deveco-dependencies.zip'
$archiveB = Join-Path $workDir 'deveco-dependencies-B.zip'
$extractedDir = Join-Path (Join-Path (Join-Path $repoRoot 'build') 'deveco') $Version
$productInfo = Join-Path $extractedDir 'product-info.json'
$baseUrl = 'file:///' + ($workDir -replace '\\', '/' -replace ' ', '%20')
$gradleArguments = @('--offline', '--console=plain', 'prepareDevEcoDependencies',
    "-PdevecoDependencyVersion=$Version", "-PdevecoObsBaseUrl=$baseUrl")
$savedDigestEnvironment = $env:DEVECO_DEPENDENCY_SHA256
$script:run = 0
$failures = 0

function New-BundleArchive([string]$Path, [string]$Marker) {
    Add-Type -AssemblyName System.IO.Compression -ErrorAction SilentlyContinue
    Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force -Path (Split-Path $Path) | Out-Null
    $stream = [System.IO.File]::Open($Path, [System.IO.FileMode]::Create)
    try {
        $zip = [System.IO.Compression.ZipArchive]::new($stream, [System.IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($entry in 'product-info.json', 'plugins/openharmony/lib/deveco-stub.jar') {
                $target = $zip.CreateEntry($entry).Open()
                $bytes = [System.Text.Encoding]::UTF8.GetBytes("{`"marker`":`"$Marker`"}")
                $target.Write($bytes, 0, $bytes.Length)
                $target.Dispose()
            }
        } finally {
            $zip.Dispose()
        }
    } finally {
        $stream.Dispose()
    }
}

function Get-Sha256([string]$Path) {
    # .NET instead of Get-FileHash: the cmdlet is unavailable in some Windows PowerShell 5.1 installations.
    $stream = [System.IO.File]::OpenRead($Path)
    try {
        $hash = [System.Security.Cryptography.SHA256]::Create().ComputeHash($stream)
    } finally {
        $stream.Dispose()
    }
    return ([System.BitConverter]::ToString($hash) -replace '-', '').ToLowerInvariant()
}

function Invoke-Gradle([string]$Scenario, [string[]]$ExtraArguments) {
    $script:run++
    $arguments = $gradleArguments + $ExtraArguments
    $output = & $gradlew @arguments 2>&1 | ForEach-Object { $_.ToString() }
    $script:lastOutput = $output -join "`n"
    $script:lastExitCode = $LASTEXITCODE
    Write-Output ("[{0}] {1}" -f $script:run, $Scenario)
    $output | Where-Object { $_ -match '^(> Task|Reusing|Calculating|BUILD|\d+ actionable|DevEco dependency bundle|\s+(expected:|actual:))' } |
        ForEach-Object { Write-Output ("      " + $_.TrimEnd()) }
}

function Assert-That([bool]$Condition, [string]$Expectation) {
    if ($Condition) {
        Write-Output ("      ok   " + $Expectation)
    } else {
        Write-Output ("      FAIL " + $Expectation)
        $script:failures++
    }
}

function Assert-VerifiedBeforeUnpack {
    $verifyIndex = $script:lastOutput.IndexOf('> Task :verifyDevEcoBundle')
    $unpackIndex = $script:lastOutput.IndexOf('> Task :prepareDevEcoDependencies')
    Assert-That ($script:lastOutput -match '(?m)^> Task :verifyDevEcoBundle( FAILED)?\r?$') 'verifyDevEcoBundle executed (not skipped)'
    Assert-That ($verifyIndex -ge 0 -and ($unpackIndex -lt 0 -or $verifyIndex -lt $unpackIndex)) 'verification ran before prepareDevEcoDependencies'
}

function Assert-Rejected([string]$ExpectedText) {
    Assert-That ($script:lastExitCode -ne 0) 'build failed'
    Assert-VerifiedBeforeUnpack
    Assert-That ($script:lastOutput -notmatch '(?m)^> Task :prepareDevEcoDependencies\r?$') 'prepareDevEcoDependencies did not unpack'
    Assert-That ($script:lastOutput.Contains($ExpectedText)) ("message contains '" + $ExpectedText + "'")
}

try {
    Remove-Item Env:DEVECO_DEPENDENCY_SHA256 -ErrorAction SilentlyContinue
    New-BundleArchive $archiveA 'AAAA'
    New-BundleArchive $archiveB 'B'
    $digestA = Get-Sha256 $archiveA
    $digestB = Get-Sha256 $archiveB
    Write-Output "archive A $archiveA"
    Write-Output "archive B $archiveB"
    Write-Output "digest A $digestA"
    Write-Output "digest B $digestB"
    if ($digestA -eq $digestB) { throw 'test archives must have different digests' }

    Invoke-Gradle 'matching digest, first resolution' @("-PdevecoDependencySha256=$digestA")
    Assert-That ($script:lastExitCode -eq 0) 'build succeeded'
    Assert-VerifiedBeforeUnpack
    Assert-That ((Get-Content $productInfo -Raw).Contains('AAAA')) 'archive A was unpacked'

    Invoke-Gradle 'matching digest again: configuration cache hit and extraction up-to-date' @("-PdevecoDependencySha256=$digestA")
    Assert-That ($script:lastExitCode -eq 0) 'build succeeded'
    Assert-That ($script:lastOutput.Contains('Reusing configuration cache.')) 'configuration cache was reused'
    Assert-VerifiedBeforeUnpack
    Assert-That ($script:lastOutput -match '> Task :prepareDevEcoDependencies UP-TO-DATE') 'extraction was reused as up-to-date'

    Remove-Item -Recurse -Force $extractedDir
    Invoke-Gradle 'matching digest again: extraction missing, re-unpacked after verification' @("-PdevecoDependencySha256=$digestA")
    Assert-That ($script:lastExitCode -eq 0) 'build succeeded'
    Assert-VerifiedBeforeUnpack
    Assert-That ($script:lastOutput -match '(?m)^> Task :prepareDevEcoDependencies\r?$') 'extraction was re-unpacked (Sync is never restored from the build cache)'
    Assert-That ($script:lastOutput -notmatch '> Task :prepareDevEcoDependencies (UP-TO-DATE|FROM-CACHE|SKIPPED)') 'extraction was neither reused, restored from cache nor skipped'
    Assert-That ((Get-Content $productInfo -Raw).Contains('AAAA')) 'archive A was re-unpacked'

    Copy-Item $archiveB $archiveA -Force
    Invoke-Gradle 'archive replaced by B (same layout) while the trusted digest is still A' @("-PdevecoDependencySha256=$digestA")
    Assert-Rejected 'SHA-256 mismatch'
    Assert-That ($script:lastOutput.Contains("expected: $digestA")) 'expected digest is the trusted one'
    Assert-That ($script:lastOutput.Contains("actual:   $digestB")) 'actual digest is that of the replaced archive'
    Assert-That ((Get-Content $productInfo -Raw).Contains('AAAA')) 'replaced archive was not unpacked; extraction still holds A'

    Invoke-Gradle 'no digest configured' @()
    Assert-Rejected 'no trusted SHA-256 digest is configured'
    Assert-That ($script:lastOutput.Contains('-PdevecoDependencySha256=')) 'configuration instructions name the property'
    Assert-That ($script:lastOutput.Contains('DEVECO_DEPENDENCY_SHA256=')) 'configuration instructions name the environment variable'

    Invoke-Gradle 'malformed digest' @('-PdevecoDependencySha256=not-a-digest')
    Assert-Rejected 'malformed'

    $env:DEVECO_DEPENDENCY_SHA256 = $digestA
    Invoke-Gradle 'digest of A supplied through the environment variable while B is in place' @()
    Assert-Rejected 'SHA-256 mismatch'

    $env:DEVECO_DEPENDENCY_SHA256 = $digestB
    Invoke-Gradle 'digest of B supplied through the environment variable' @()
    Assert-That ($script:lastExitCode -eq 0) 'build succeeded'
    Assert-VerifiedBeforeUnpack
    Assert-That ((Get-Content $productInfo -Raw).Contains('"B"')) 'archive B was unpacked'
} catch {
    Write-Output ("FAILED: " + $_)
    $script:failures++
} finally {
    Remove-Item Env:DEVECO_DEPENDENCY_SHA256 -ErrorAction SilentlyContinue
    if ($null -ne $savedDigestEnvironment) { $env:DEVECO_DEPENDENCY_SHA256 = $savedDigestEnvironment }
    Remove-Item -Recurse -Force $extractedDir -ErrorAction SilentlyContinue
    Remove-Item -Recurse -Force $workDir -ErrorAction SilentlyContinue
}

if ($script:failures -gt 0) {
    Write-Output ("verifyDevEcoBundle offline test: {0} FAILED check(s)" -f $script:failures)
    exit 1
}
Write-Output 'verifyDevEcoBundle offline test: all checks passed'
exit 0
