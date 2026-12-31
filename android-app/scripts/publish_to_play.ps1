param(
    [string]$ServiceAccountJson = $env:VELA_PLAY_JSON,
    [ValidateSet('internal', 'alpha', 'beta', 'production')]
    [string]$Track = 'internal',
    [ValidateSet('draft', 'completed')]
    [string]$Status = 'draft',
    [string]$AabPath = '',
    [string]$ReleaseName = '',
    [int]$ExistingVersionCode = 0,
    [switch]$ChangesNotSentForReview,
    [switch]$SkipGraphics
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($ServiceAccountJson)) {
    throw "Provide -ServiceAccountJson <path> or set `$env:VELA_PLAY_JSON."
}
if (-not (Test-Path $ServiceAccountJson)) {
    throw "Service account JSON not found: $ServiceAccountJson"
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$packageName = 'org.velamessages.app'
$distDir = Join-Path $repoRoot 'release-dist'
$metaDir = Join-Path $repoRoot 'fastlane\metadata\android\en-US'
$mappingPath = Join-Path $distDir 'mapping.txt'

if ($ExistingVersionCode -gt 0) {
    if ([string]::IsNullOrWhiteSpace($ReleaseName)) {
        $ReleaseName = "$ExistingVersionCode"
    }
    Write-Output "=== Promoting existing versionCode: $ExistingVersionCode (ReleaseName: $ReleaseName) ==="
} else {
    if ([string]::IsNullOrWhiteSpace($AabPath)) {
        $latestAab = Get-ChildItem $distDir -Filter 'vela-messages-*-play.aab' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (-not $latestAab) { throw "No vela-messages-*-play.aab found in $distDir" }
        $aabPath = $latestAab.FullName
    } else {
        $aabPath = $AabPath
    }
    if ([string]::IsNullOrWhiteSpace($ReleaseName)) {
        if ((Split-Path $aabPath -Leaf) -match 'v([0-9]+\.[0-9]+\.[0-9]+)') {
            $ReleaseName = $Matches[1]
        } else {
            $ReleaseName = '1.0.1'
        }
    }
    if (-not (Test-Path $aabPath)) { throw "AAB not found: $aabPath" }
    Write-Output "=== Target AAB: $(Split-Path $aabPath -Leaf) (ReleaseName: $ReleaseName) ==="
}

$sa = Get-Content $ServiceAccountJson -Raw | ConvertFrom-Json

function To-B64Url([byte[]]$bytes) {
    return [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

Write-Output "=== Authenticating as $($sa.client_email) ==="
$now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$hdr = To-B64Url ([Text.Encoding]::UTF8.GetBytes((@{ alg = 'RS256'; typ = 'JWT'; kid = $sa.private_key_id } | ConvertTo-Json -Compress)))
$claim = To-B64Url ([Text.Encoding]::UTF8.GetBytes((@{
    iss = $sa.client_email
    scope = 'https://www.googleapis.com/auth/androidpublisher'
    aud = $sa.token_uri
    iat = $now
    exp = $now + 300
} | ConvertTo-Json -Compress)))
$unsigned = "$hdr.$claim"

$rsa = [System.Security.Cryptography.RSA]::Create()
$rsa.ImportFromPem($sa.private_key)
$sig = $rsa.SignData([Text.Encoding]::UTF8.GetBytes($unsigned), [System.Security.Cryptography.HashAlgorithmName]::SHA256, [System.Security.Cryptography.RSASignaturePadding]::Pkcs1)
$rsa.Dispose()
$jwt = "$unsigned.$(To-B64Url $sig)"

$tokenResp = Invoke-RestMethod -Method Post -Uri $sa.token_uri -ContentType 'application/x-www-form-urlencoded' -Body (
    "grant_type=$([Uri]::EscapeDataString('urn:ietf:params:oauth:grant-type:jwt-bearer'))&assertion=$([Uri]::EscapeDataString($jwt))"
)
$headers = @{ Authorization = "Bearer $($tokenResp.access_token)" }
$base = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$packageName"
$uploadBase = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$packageName"

Write-Output "=== Creating Play Edit for $packageName ==="
try {
    $edit = Invoke-RestMethod -Method Post -Uri "$base/edits" -Headers $headers -ContentType 'application/json' -Body '{}'
} catch {
    $code = $_.Exception.Response.StatusCode.value__
    if ($code -eq 404) {
        throw "Google Play returned 404: '$packageName' has not been created in Play Console yet. Create the app entry once in Play Console UI (https://play.google.com/console), upload the first AAB once, then re-run this script."
    }
    throw
}
$editId = $edit.id
Write-Output "Edit ID: $editId"

if ($ExistingVersionCode -gt 0) {
    $versionCode = $ExistingVersionCode
    Write-Output "=== Using existing uploaded versionCode: $versionCode (skipping AAB & mapping upload) ==="
} else {
    Write-Output "=== Uploading AAB ==="
    $bundle = Invoke-RestMethod -Method Post `
        -Uri "$uploadBase/edits/$editId/bundles?uploadType=media" `
        -Headers $headers `
        -ContentType 'application/octet-stream' `
        -InFile $aabPath
    $versionCode = $bundle.versionCode
    Write-Output "Uploaded versionCode: $versionCode"

    if (Test-Path $mappingPath) {
        Write-Output "=== Uploading R8 mapping.txt ==="
        try {
            Invoke-RestMethod -Method Post `
                -Uri "$uploadBase/edits/$editId/apks/$versionCode/deobfuscationFiles/proguard?uploadType=media" `
                -Headers $headers `
                -ContentType 'application/octet-stream' `
                -InFile $mappingPath | Out-Null
        } catch {
            Write-Output "  Note: mapping.txt upload skipped ($($_.ErrorDetails.Message))"
        }
    }
}

Write-Output "=== Updating App Details ==="
$detailsBody = @{
    defaultLanguage = 'en-US'
    contactEmail = 'support@499apps.com'
    contactWebsite = 'https://499apps.com/vela/'
} | ConvertTo-Json
Invoke-RestMethod -Method Put -Uri "$base/edits/$editId/details" -Headers $headers -ContentType 'application/json' -Body $detailsBody | Out-Null

Write-Output "=== Updating en-US Store Listing ==="
$listingBody = @{
    language = 'en-US'
    title = (Get-Content (Join-Path $metaDir 'title.txt') -Raw).Trim()
    shortDescription = (Get-Content (Join-Path $metaDir 'short_description.txt') -Raw).Trim()
    fullDescription = (Get-Content (Join-Path $metaDir 'full_description.txt') -Raw).Trim()
} | ConvertTo-Json -Depth 4
Invoke-RestMethod -Method Put -Uri "$base/edits/$editId/listings/en-US" -Headers $headers -ContentType 'application/json' -Body $listingBody | Out-Null

if (-not $SkipGraphics) {
    Write-Output "=== Uploading Icon, Feature Graphic & Screenshots ==="
    $iconPath = Join-Path $metaDir 'images\icon.png'
    $fgPath = Join-Path $metaDir 'images\featureGraphic.png'
    $shotsDir = Join-Path $metaDir 'images\phoneScreenshots'

    foreach ($spec in @(
        @{ Type = 'icon'; Path = $iconPath },
        @{ Type = 'featureGraphic'; Path = $fgPath }
    )) {
        if (Test-Path $spec.Path) {
            try { Invoke-RestMethod -Method Delete -Uri "$base/edits/$editId/listings/en-US/$($spec.Type)" -Headers $headers | Out-Null } catch {}
            Invoke-RestMethod -Method Post -Uri "$uploadBase/edits/$editId/listings/en-US/$($spec.Type)?uploadType=media" -Headers $headers -ContentType 'image/png' -InFile $spec.Path | Out-Null
            Write-Output "  Uploaded $($spec.Type): $(Split-Path $spec.Path -Leaf)"
        }
    }

    if (Test-Path $shotsDir) {
        try { Invoke-RestMethod -Method Delete -Uri "$base/edits/$editId/listings/en-US/phoneScreenshots" -Headers $headers | Out-Null } catch {}
        Get-ChildItem $shotsDir -Filter '*.png' | Sort-Object Name | ForEach-Object {
            Invoke-RestMethod -Method Post -Uri "$uploadBase/edits/$editId/listings/en-US/phoneScreenshots?uploadType=media" -Headers $headers -ContentType 'image/png' -InFile $_.FullName | Out-Null
            Write-Output "  Uploaded screenshot: $($_.Name)"
        }
    }
}

Write-Output "=== Assigning Release to Track: $Track ($Status) ==="
$notesPath = Join-Path $metaDir "changelogs\$versionCode.txt"
$releaseNotes = if (Test-Path $notesPath) { (Get-Content $notesPath -Raw).Trim() } else { 'Vela Messages v1.0.0 release.' }
$trackBody = @{
    track = $Track
    releases = @(
        @{
            name = "$ReleaseName"
            status = $Status
            versionCodes = @("$versionCode")
            releaseNotes = @(
                @{ language = 'en-US'; text = $releaseNotes }
            )
        }
    )
} | ConvertTo-Json -Depth 6
try {
    Invoke-RestMethod -Method Put -Uri "$base/edits/$editId/tracks/$Track" -Headers $headers -ContentType 'application/json' -Body $trackBody | Out-Null

    Write-Output "=== Validating & Committing Edit ==="
    $valResp = Invoke-RestMethod -Method Post -Uri "$base/edits/${editId}:validate" -Headers $headers
    Write-Output "Validated edit ID: $($valResp.id)"
    $commitUri = if ($ChangesNotSentForReview) {
        "$base/edits/${editId}:commit?changesNotSentForReview=true"
    } else {
        "$base/edits/${editId}:commit"
    }
    $commitResp = Invoke-RestMethod -Method Post -Uri $commitUri -Headers $headers
    Write-Output "Committed edit ID: $($commitResp.id)"
    Write-Output "=== DONE! Released $packageName v$ReleaseName (versionCode $versionCode) to '$Track' ($Status) ==="
} catch {
    if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
        Write-Output "=== PLAY_API_ERROR: $($_.ErrorDetails.Message) ==="
    }
    throw
}
