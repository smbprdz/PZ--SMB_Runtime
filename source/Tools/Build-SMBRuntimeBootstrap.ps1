param(
    [Parameter(Mandatory = $true)]
    [string]$PublicKeyBase64,
    [string]$JdkRoot = '',
    [string]$OutputJar = '',
    [string]$ReportPath = '',
    [string]$Version = '0.6.0'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-SMBRuntimeBootstrapSha256 {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $stream = [IO.File]::OpenRead($PathValue)
    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        return [BitConverter]::ToString(
            $sha256.ComputeHash($stream)).Replace('-', '')
    }
    finally {
        $sha256.Dispose()
        $stream.Dispose()
    }
}

$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$domainRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot '..\..\..'))
if ([string]::IsNullOrWhiteSpace($JdkRoot)) {
    $JdkRoot = Join-Path $domainRoot 'reports\tools\jdk25\jdk-25.0.3+9'
}
$JdkRoot = [IO.Path]::GetFullPath($JdkRoot).TrimEnd('\')
$bootstrapRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot `
    'Development\bootstrap'))
$sourceRoot = [IO.Path]::GetFullPath((Join-Path $bootstrapRoot `
    'src\main\java'))
if ([string]::IsNullOrWhiteSpace($OutputJar)) {
    $OutputJar = Join-Path $bootstrapRoot 'dist\SMB_Runtime-bootstrap.jar'
}
$outputFull = [IO.Path]::GetFullPath($OutputJar)
$outputParent = [IO.Path]::GetFullPath((Split-Path -Parent $outputFull)).TrimEnd('\')
$buildRoot = [IO.Path]::GetFullPath((Join-Path $outputParent `
    ('.' + [IO.Path]::GetFileName($outputFull) + '.build')))
if (-not $buildRoot.StartsWith($outputParent + '\',
        [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Bootstrap scratch build root escaped the output directory.'
}
if ([string]::IsNullOrWhiteSpace($ReportPath)) {
    $ReportPath = $outputFull + '.build.json'
}
$reportFull = [IO.Path]::GetFullPath($ReportPath)
$javac = Join-Path $JdkRoot 'bin\javac.exe'
$jarTool = Join-Path $JdkRoot 'bin\jar.exe'
if ($Version -cnotmatch '^[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}$') {
    throw "Invalid bootstrap version: $Version"
}

foreach ($required in @($sourceRoot, $javac, $jarTool)) {
    if (-not (Test-Path -LiteralPath $required)) {
        throw "Required bootstrap build input missing: $required"
    }
}

try {
    $publicKeyBytes = [Convert]::FromBase64String($PublicKeyBase64.Trim())
}
catch {
    throw 'Bootstrap public key is not valid Base64.'
}
if ($publicKeyBytes.Length -ne 44) {
    throw "Unexpected Ed25519 X.509 public key length: $($publicKeyBytes.Length)"
}

$expectedSources = @(
    'com\simbaproduz\smbruntime\bootstrap\SMBRuntimeApplicationClassLoader.java',
    'com\simbaproduz\smbruntime\bootstrap\SMBRuntimeBootstrap.java',
    'com\simbaproduz\smbruntime\bootstrap\SMBRuntimeBootstrapAgent.java',
    'com\simbaproduz\smbruntime\bootstrap\SMBRuntimeBootstrapTrust.java'
)
$sources = @(Get-ChildItem -LiteralPath $sourceRoot -Recurse -File `
        -Filter '*.java' | Where-Object {
            -not $_.FullName.StartsWith($buildRoot + '\',
                [StringComparison]::OrdinalIgnoreCase)
        } | Sort-Object FullName)
$actualRelative = @($sources | ForEach-Object {
    $_.FullName.Substring($sourceRoot.Length + 1)
})
if (($actualRelative -join "`n") -cne ($expectedSources -join "`n")) {
    throw "Bootstrap source surface changed: $($actualRelative -join ',')"
}

if (Test-Path -LiteralPath $buildRoot) {
    $buildItem = Get-Item -LiteralPath $buildRoot -Force
    if ($buildItem.Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw "Refusing to clean reparse-point build root: $buildRoot"
    }
    Remove-Item -LiteralPath $buildRoot -Recurse -Force
}
$generatedRoot = Join-Path $buildRoot 'generated'
$classesRoot = Join-Path $buildRoot 'classes'
[IO.Directory]::CreateDirectory($generatedRoot) | Out-Null
[IO.Directory]::CreateDirectory($classesRoot) | Out-Null

$generatedSources = [Collections.Generic.List[string]]::new()
foreach ($source in $sources) {
    $relative = $source.FullName.Substring($sourceRoot.Length + 1)
    $destination = Join-Path $generatedRoot $relative
    [IO.Directory]::CreateDirectory((Split-Path -Parent $destination)) |
        Out-Null
    $text = [IO.File]::ReadAllText($source.FullName)
    if ($relative.EndsWith('SMBRuntimeBootstrapTrust.java')) {
        $token = '__SMB_RUNTIME_RELEASE_PUBLIC_KEY_X509_BASE64__'
        if (([regex]::Matches($text, [regex]::Escape($token))).Count -ne 1) {
            throw 'Bootstrap trust source does not contain exactly one key token.'
        }
        $text = $text.Replace($token, $PublicKeyBase64.Trim())
    }
    elseif ($relative.EndsWith('SMBRuntimeBootstrap.java')) {
        $versionPattern =
            'private static final String VERSION = "[0-9]+\.[0-9]+\.[0-9]+";'
        if (([regex]::Matches($text, $versionPattern)).Count -ne 1) {
            throw 'Bootstrap source does not contain exactly one version literal.'
        }
        $text = [regex]::Replace($text, $versionPattern,
            "private static final String VERSION = `"$Version`";")
    }
    [IO.File]::WriteAllText($destination, $text,
        [Text.UTF8Encoding]::new($false))
    $generatedSources.Add($destination)
}

& $javac -encoding UTF-8 --release 17 -Xlint:all -Werror `
    -d $classesRoot @($generatedSources)
if ($LASTEXITCODE -ne 0) {
    throw "Bootstrap compilation failed with exit code $LASTEXITCODE"
}

$manifest = Join-Path $buildRoot 'MANIFEST.MF'
$manifestText = @"
Manifest-Version: 1.0
Premain-Class: com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrapAgent
Can-Redefine-Classes: false
Can-Retransform-Classes: false
Implementation-Title: SMB Runtime Bootstrap
Implementation-Version: $Version
Implementation-Vendor-Id: com.simbaproduz

"@
[IO.File]::WriteAllText($manifest, $manifestText,
    [Text.UTF8Encoding]::new($false))

$fixedTime = [DateTime]::SpecifyKind(
    [DateTime]::new(2000, 1, 1, 0, 0, 0), [DateTimeKind]::Utc)
Get-ChildItem -LiteralPath $classesRoot -Recurse -Force | ForEach-Object {
    $_.LastWriteTimeUtc = $fixedTime
}
(Get-Item -LiteralPath $manifest).LastWriteTimeUtc = $fixedTime

$candidate = Join-Path $buildRoot 'SMB_Runtime-bootstrap.jar'
& $jarTool --create --file $candidate --date=2000-01-01T00:00:00Z `
    --manifest $manifest `
    -C $classesRoot .
if ($LASTEXITCODE -ne 0) {
    throw "Bootstrap packaging failed with exit code $LASTEXITCODE"
}

$entries = @(& $jarTool --list --file $candidate)
if ($LASTEXITCODE -ne 0) {
    throw 'Unable to list bootstrap candidate JAR.'
}
$classEntries = @($entries | Where-Object { $_.EndsWith('.class') })
$expectedClassEntries = @(
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeApplicationClassLoader.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$BootstrapConfig.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$BootstrapFailure.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$ClassLoaderPlan.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$CoreManifest.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$CoreManifestFiles.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$GameProfile.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$GameSelection.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$JsonParser.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$ModuleManifest.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap$ModulePlan.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrap.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrapAgent.class',
    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrapTrust.class'
)
if (($classEntries -join "`n") -cne ($expectedClassEntries -join "`n")) {
    throw "Bootstrap JAR class surface changed: $($classEntries -join ',')"
}
if ($entries -match '^org/' -or $entries -match '^com/simbaproduz/smbruntime/SMBRuntimeAgent') {
    throw 'Bootstrap JAR contains a forbidden dependency or core entrypoint.'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [IO.Compression.ZipFile]::OpenRead($candidate)
try {
    $manifestEntry = $archive.GetEntry('META-INF/MANIFEST.MF')
    if ($null -eq $manifestEntry) {
        throw 'Bootstrap JAR manifest missing.'
    }
    $reader = [IO.StreamReader]::new($manifestEntry.Open(),
        [Text.Encoding]::UTF8)
    try { $actualManifest = $reader.ReadToEnd() } finally { $reader.Dispose() }
}
finally {
    $archive.Dispose()
}
$unfoldedManifest = $actualManifest -replace "\r?\n ", ''
if ($unfoldedManifest -notmatch '(?m)^Premain-Class: com\.simbaproduz\.smbruntime\.bootstrap\.SMBRuntimeBootstrapAgent\s*$' `
        -or $unfoldedManifest -match '(?m)^Class-Path:') {
    throw 'Bootstrap JAR manifest contract failed.'
}

[IO.Directory]::CreateDirectory((Split-Path -Parent $outputFull)) | Out-Null
$temporary = $outputFull + '.new-' + [Guid]::NewGuid().ToString('N')
try {
    [IO.File]::Copy($candidate, $temporary, $true)
    if (Test-Path -LiteralPath $outputFull -PathType Leaf) {
        $backup = $outputFull + '.backup-' + [Guid]::NewGuid().ToString('N')
        try {
            [IO.File]::Replace($temporary, $outputFull, $backup)
        }
        finally {
            if (Test-Path -LiteralPath $backup) {
                Remove-Item -LiteralPath $backup -Force
            }
        }
    } else {
        [IO.File]::Move($temporary, $outputFull)
    }
    $temporary = $null
}
finally {
    if ($null -ne $temporary -and (Test-Path -LiteralPath $temporary)) {
        Remove-Item -LiteralPath $temporary -Force
    }
}

$hash = Get-SMBRuntimeBootstrapSha256 -PathValue $outputFull
$report = [ordered]@{
    schema = 'smb-runtime-bootstrap-build-v1'
    pass = $true
    version = $Version
    output = $outputFull
    sha256 = $hash
    length = (Get-Item -LiteralPath $outputFull).Length
    classEntries = $classEntries
    sourceManifest = @($sources | ForEach-Object {
        [ordered]@{
            relative = $_.FullName.Substring($sourceRoot.Length + 1).Replace('\', '/')
            sha256 = Get-SMBRuntimeBootstrapSha256 -PathValue $_.FullName
        }
    })
}
[IO.Directory]::CreateDirectory((Split-Path -Parent $reportFull)) | Out-Null
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $reportFull `
    -Encoding UTF8
Write-Output "SMB_RUNTIME_BOOTSTRAP_BUILD_PASS jar=$outputFull sha256=$hash"
