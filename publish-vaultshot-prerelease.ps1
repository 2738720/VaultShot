<#
.SYNOPSIS
    Updates VaultShot's auto-release workflow for smart pre-release updates, merges v2.6.0 release notes, commits, and pushes to GitHub.
.DESCRIPTION
    1. Upgrades .github/workflows/auto-release.yml so pushes to main automatically replace APKs and release notes
       on your latest active Pre-release (and automatically resume normal version bumps once you promote it to a full release).
    2. Updates RELEASE_NOTES.md and CHANGELOG.md with the merged v2.6.0 release notes (including AI Object Remover & Upgraded AI Blemish Remover).
    3. Commits and pushes to origin main to trigger GitHub Actions.
.PARAMETER ProjectRoot
    Path to your VaultShot project root folder (defaults to current directory).
.PARAMETER NoPush
    If set, updates files and commits locally without pushing to GitHub.
#>
param(
    [string]$ProjectRoot = ".",
    [switch]$NoPush
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path $ProjectRoot).Path
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

$wfFull = Join-Path $root ".github/workflows/auto-release.yml"
if (-not (Test-Path $wfFull)) {
    Write-Error "VaultShot repo not found at '$root'. Run this from your VaultShot root folder or pass -ProjectRoot <path>."
    exit 1
}

function Decode-GzipB64Utf8([string]$b64) {
    $bytes = [System.Convert]::FromBase64String($b64)
    $ms = New-Object System.IO.MemoryStream(, $bytes)
    $gz = New-Object System.IO.Compression.GZipStream($ms, [System.IO.Compression.CompressionMode]::Decompress)
    $sr = New-Object System.IO.StreamReader($gz, [System.Text.Encoding]::UTF8)
    try { return $sr.ReadToEnd() } finally { $sr.Dispose(); $gz.Dispose(); $ms.Dispose() }
}

function Write-PreserveEol([string]$path, [string]$contentLf) {
    $useCrlf = $true
    if (Test-Path $path) {
        $existing = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
        $useCrlf = $existing.Contains("`r`n")
    }
    $final = if ($useCrlf) { $contentLf.Replace("`n", "`r`n") } else { $contentLf }
    [System.IO.File]::WriteAllText($path, $final, $utf8NoBom)
}

Write-Host "1/4 Updating .github/workflows/auto-release.yml (smart pre-release in-place updates)..." -ForegroundColor Yellow
$wfContent = Decode-GzipB64Utf8 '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'
Write-PreserveEol $wfFull $wfContent
Write-Host "  [OK] .github/workflows/auto-release.yml" -ForegroundColor Green

Write-Host "2/4 Updating RELEASE_NOTES.md & CHANGELOG.md with merged v2.6.0 notes..." -ForegroundColor Yellow
$notesContent = Decode-GzipB64Utf8 'H4sIAMKMIGsC/11TzW4TMRC+9ylGqlQgSiLEgQM3ihCqxE/UCDjP7s5m3dielT1OWk48BE/Ik/DZSVuJ247t+eb7mb28pJ8T24tMX+VILtIPLt62kxod3qzfrl9fXCxosaiX72/oW3cnvdGtBD1IerdY0K2W3eQfqEslT1RPqcQjR5OBtL3OSxpctsS9OY2oNNEMfO00dJJyHbqpNW2tDE7//v6DSSUOuDOOQyabhMbi/RmQcEjOMuWJBz22MjVGwDLqvXAEI0Y11oMjvqJUZgBKQi+PziZ0kY6jd1Hos/bsKeggZKqv1k3x93mXeIAKkLn2EhzknXXTFW2S9C5DD11X4dWJL5z2FGCem71QnhUMK7VJAI7JgRgSIFYxMru4wytgz5wzjfAkspXEfkmzJllx36MyvNyjBdNgnaXSPFxSx/0e1DqopBzKsJPVmESeFG3U5QxyVdOSJrebVgBABtkocN7TweXCHmFUhiNakImLs7po5yiz+yX5Pyu2gZPRh6RzEwye9MyzPIczJg4QSIOYNMZNYAtGEtiLmaRVx55jD9gegG0N+NEX4/k0+ibMCZY/jj7tycfBmbbt2wbVGuoSSkEmCWyP2R2EBG8qBQTqM7XEo5rrhbu6rY0BSZwqgyDxnBUPdyVbq0/zN+pr8FfYTe6cd/ZQx34S6ECqsyQICxWD3InpM1ZXdnD2Xk7pMo0wvzLNZ84k9+h3UpsZFmANHrQkOtQfcH3xD4frMEaZAwAA'
Write-PreserveEol (Join-Path $root "RELEASE_NOTES.md") $notesContent

$changelogPath = Join-Path $root "CHANGELOG.md"
if (Test-Path $changelogPath) {
    $cl = [System.IO.File]::ReadAllText($changelogPath, [System.Text.Encoding]::UTF8).Replace("`r`n", "`n")
    $clEntry = "## v2.6.0`n`n" + ($notesContent -replace "^## What's New in VaultShot v2\.6\.0`n`n", "")
    if ($cl -match "(?ms)^## v2\.6\.0.*?(?=^## v|\z)") {
        $cl = [regex]::Replace($cl, "(?ms)^## v2\.6\.0.*?(?=^## v|\z)", $clEntry + "`n")
    } else {
        $cl = $clEntry + "`n" + $cl
    }
    Write-PreserveEol $changelogPath $cl
}
Write-Host "  [OK] RELEASE_NOTES.md & CHANGELOG.md" -ForegroundColor Green

Write-Host "3/4 Staging & committing changes..." -ForegroundColor Yellow
Push-Location $root
try {
    git add -A
    $status = git status --porcelain
    if (-not $status) {
        Write-Host "  No new changes to commit." -ForegroundColor Cyan
    } else {
        git commit -m "Upgrade AI Blemish Remover, add AI Object Remover, rework brush UI, and update v2.6.0 pre-release"
        Write-Host "  [OK] Committed changes" -ForegroundColor Green
    }

    if ($NoPush) {
        Write-Host "4/4 Skipping push (-NoPush set)." -ForegroundColor Cyan
    } else {
        Write-Host "4/4 Pushing to origin main..." -ForegroundColor Yellow
        git push origin main
        Write-Host "  [OK] Pushed! GitHub Actions will now build new APKs and replace the files & notes on your v2.6.0 pre-release." -ForegroundColor Green
    }
} finally {
    Pop-Location
}
