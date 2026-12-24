<#
.SYNOPSIS
    Export a clean, single-commit snapshot of this repository for public release.

.DESCRIPTION
    Exports the current HEAD tree (tracked files only, via git archive) into -Out, scans every
    exported file for personal data and credential-shaped strings, and - only if the scan is
    clean - initialises a fresh git repository there with exactly one commit
    ("Initial public release") under the given author identity. No remote is created and
    nothing is pushed; publishing stays a manual step for the owner.

    The scan fails closed (exit code 1, no repository created) on any of:
      * a gmail.com address anywhere in file content, except the project's own public one
      * a literal Windows user-path prefix (drive letter, "Users", backslash or slash form)
      * a 192.168.x.x LAN address
      * a PEM private-key header, an sk- style key, a Google API key shape, or a ghp_ token
      * a risky filename (*.jks, *.keystore, keystore.properties, local.properties, .env*)
    Hits are printed masked (first 4 characters + ellipsis) with file and pattern name.

    Two documented exclusions, because both contain the patterns by construction:
      * this script itself (scripts/make-public-snapshot.ps1) - it defines the patterns;
      * detekt baseline files (*/detekt/baseline.xml) - they only echo source-line text as
        issue IDs. Baseline hits are still scanned and printed as WARNINGS, but they do not
        fail the run; regenerate the baselines before publishing if you want them scrubbed.

.PARAMETER Out
    Destination directory. Default: "clavent-public" next to the repository root.
    The script refuses to run if the directory exists and is not empty.

.PARAMETER AuthorName
    Author name for the single snapshot commit. Default: Clavent.

.PARAMETER AuthorEmail
    Author e-mail for the single snapshot commit. Default is the placeholder
    noreply@example.invalid - replace it with the identity you want on the public repo.
    Never rely on a default here: a personal address would become public commit metadata.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/make-public-snapshot.ps1
    powershell -ExecutionPolicy Bypass -File scripts/make-public-snapshot.ps1 -Out ..\clavent-public -AuthorName "Your Name" -AuthorEmail "you@example.org"
#>
param(
    [string]$Out = "",
    [string]$AuthorName = "Clavent",
    [string]$AuthorEmail = "noreply@example.invalid"
)

$ErrorActionPreference = "Stop"

function Fail([string]$Message) {
    Write-Host "ERROR: $Message" -ForegroundColor Red
    exit 1
}

function Mask([string]$Text) {
    $ellipsis = [string][char]0x2026
    if ($Text.Length -le 4) { return $Text + $ellipsis }
    return $Text.Substring(0, 4) + $ellipsis
}

function CheckGit([string]$What) {
    if ($LASTEXITCODE -ne 0) { Fail "$What failed (git exit $LASTEXITCODE)." }
}

if ($AuthorName.Trim() -eq "" -or $AuthorEmail -notmatch '^[^@\s]+@[^@\s]+$') {
    Fail "Pass a plausible -AuthorName and -AuthorEmail (got '$AuthorName' / '$AuthorEmail')."
}

$repoRoot = (& git -C $PSScriptRoot rev-parse --show-toplevel)
CheckGit "git rev-parse"
$repoRoot = $repoRoot.Trim()
$head = (& git -C $repoRoot rev-parse --short HEAD)
CheckGit "git rev-parse HEAD"
$head = $head.Trim()

if ($Out.Trim() -eq "") {
    $Out = Join-Path (Split-Path $repoRoot -Parent) "clavent-public"
}
$outFull = [IO.Path]::GetFullPath($Out).TrimEnd([IO.Path]::DirectorySeparatorChar, [IO.Path]::AltDirectorySeparatorChar)

if (Test-Path -LiteralPath $outFull) {
    $existing = Get-ChildItem -LiteralPath $outFull -Force | Select-Object -First 1
    if ($null -ne $existing) {
        Fail "Refusing to run: -Out '$outFull' already exists and is not empty. Pick another directory."
    }
}

$dirty = & git -C $repoRoot status --porcelain
CheckGit "git status"
if ($dirty) {
    Write-Host "WARNING: working tree has uncommitted changes; exporting committed HEAD ($head) as-is." -ForegroundColor Yellow
}

Write-Host "Exporting HEAD $head from $repoRoot"
Write-Host "Destination: $outFull"

New-Item -ItemType Directory -Force -Path $outFull | Out-Null
$zipPath = Join-Path ([IO.Path]::GetTempPath()) ("clavent-snapshot-" + [guid]::NewGuid().ToString("N") + ".zip")
& git -C $repoRoot archive --format=zip --output=$zipPath HEAD
CheckGit "git archive"
try {
    Expand-Archive -LiteralPath $zipPath -DestinationPath $outFull -Force
} finally {
    Remove-Item -LiteralPath $zipPath -Force -ErrorAction SilentlyContinue
}

# The public copy has no history to count, so the version code travels in version.properties.
$commitCount = (& git rev-list --count HEAD).Trim()
CheckGit "git rev-list"
[IO.File]::AppendAllText((Join-Path $outFull 'version.properties'), "code=$commitCount`n")

# --- Final scan over the exported files -------------------------------------
$patterns = @(
    @{ Name = "gmail-address";    Regex = [regex]::new('(?<![A-Za-z0-9._%+\-])(?!claventofficial@)[A-Za-z0-9._%+\-]+@gmail\.com') }
    @{ Name = "windows-user-path-backslash"; Regex = [regex]::new('C:\\Users\\') }
    @{ Name = "windows-user-path-slash";     Regex = [regex]::new('C:/Users/') }
    @{ Name = "lan-ip-192.168";   Regex = [regex]::new('192\.168\.') }
    @{ Name = "private-key-header"; Regex = [regex]::new('BEGIN .*PRIVATE KEY') }
    @{ Name = "sk-key";           Regex = [regex]::new('sk-[A-Za-z0-9]{20,}') }
    @{ Name = "google-api-key";   Regex = [regex]::new('AIza[0-9A-Za-z_-]{30,}') }
    @{ Name = "github-token-ghp"; Regex = [regex]::new('ghp_') }
)
$riskyNamePatterns = @('*.jks', '*.keystore', 'keystore.properties', 'local.properties', '.env*')

$selfPath = Join-Path $outFull 'scripts\make-public-snapshot.ps1'
$hits = New-Object System.Collections.Generic.List[string]
$baselineHits = New-Object System.Collections.Generic.List[string]

$files = Get-ChildItem -LiteralPath $outFull -Recurse -File -Force
foreach ($file in $files) {
    if ($file.FullName -eq $selfPath) { continue }
    $rel = $file.FullName.Substring($outFull.Length).TrimStart('\', '/')
    $relSlash = $rel -replace '\\', '/'
    $isBaseline = $relSlash -match '(^|/)detekt/baseline\.xml$'
    if ($isBaseline) { $target = $baselineHits } else { $target = $hits }

    if ($riskyNamePatterns | Where-Object { $file.Name -like $_ }) {
        $target.Add("HIT: $rel [risky-filename] $(Mask $file.Name)")
    }

    try {
        $text = [IO.File]::ReadAllText($file.FullName)
    } catch {
        $target.Add("HIT: $rel [unreadable] $(Mask $file.Name)")
        continue
    }
    foreach ($pattern in $patterns) {
        $match = $pattern.Regex.Match($text)
        if ($match.Success) {
            $target.Add("HIT: $rel [$($pattern.Name)] $(Mask $match.Value)")
        }
    }
}

if ($baselineHits.Count -gt 0) {
    Write-Host ""
    Write-Host "Detekt baseline echoes (warnings only, see header):" -ForegroundColor Yellow
    $baselineHits | ForEach-Object { Write-Host "  $_" }
}

if ($hits.Count -gt 0) {
    Write-Host ""
    Write-Host "Scan FAILED with $($hits.Count) hit(s) (first hit per file/pattern shown):" -ForegroundColor Red
    $hits | ForEach-Object { Write-Host "  $_" }
    Write-Host "No repository was created. Exported files were left at $outFull for inspection."
    exit 1
}
Write-Host "Scan clean: no personal data or credential patterns in $($files.Count) exported files."

# --- Fresh single-commit repository -----------------------------------------
& git -C $outFull init -b main
CheckGit "git init"
& git -C $outFull config user.name $AuthorName
CheckGit "git config user.name"
& git -C $outFull config user.email $AuthorEmail
CheckGit "git config user.email"
& git -C $outFull config commit.gpgsign false
# Force-add: the exported tree is committed as-is. A plain add would silently drop exported
# files that the snapshot's own .gitignore covers (e.g. reports/); the scan above already
# covered every exported file, and the directory holds only git-archive output (tracked HEAD files).
& git -C $outFull add -A -f
CheckGit "git add"
& git -C $outFull commit -m "Initial public release"
CheckGit "git commit"

$commit = (& git -C $outFull rev-parse HEAD).Trim()
$sizeBytes = (Get-ChildItem -LiteralPath $outFull -Recurse -File -Force | Measure-Object -Property Length -Sum).Sum
Write-Host "Snapshot commit: $commit"
Write-Host "Snapshot size: $sizeBytes bytes ($([math]::Round($sizeBytes / 1MB, 2)) MB) at $outFull"
Write-Host "No remote configured; nothing was pushed."
exit 0
