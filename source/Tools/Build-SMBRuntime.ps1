param(
    [string]$GameRoot = '',
    [string]$JdkRoot = '',
    [string]$AsmJar = '',
    [string]$AsmTreeJar = '',
    [string]$AsmCommonsJar = '',
    [string]$OutputRoot = '',
    [string]$Version = '0.6.0',
    # Certified game profiles; must equal SMBRuntimeConstants.CERTIFIED_PROFILES.
    [string]$ProfilesPath = '',
    # Extra game JARs to search when proving each profile. The Steam install
    # and C:\PZ_BUILDS are always searched.
    [string[]]$ProfileGameJars = @(),
    # Instrumentation bridge JAR; its digest must be pinned in
    # SMBRuntimeConstants.INSTRUMENT_BRIDGE_JAR_SHA256.
    [string]$BridgeJar = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-Sha256 {
    param([Parameter(Mandatory = $true)][string]$Path)
    return (Get-FileHash -Algorithm SHA256 -LiteralPath $Path).Hash
}

function Get-NativeVersion {
    param([Parameter(Mandatory = $true)][string]$Executable)
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $Executable -version 2>&1
        $exit = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previous
    }
    if ($exit -ne 0) {
        throw "Unable to query tool version: $Executable"
    }
    return ($output | Out-String).Trim()
}

function Assert-SafeScratch {
    param(
        [Parameter(Mandatory = $true)][string]$Scratch,
        [Parameter(Mandatory = $true)][string]$Parent
    )
    $scratchFull = [IO.Path]::GetFullPath($Scratch)
    $parentFull = [IO.Path]::GetFullPath($Parent).TrimEnd('\')
    if (-not $scratchFull.StartsWith($parentFull + '\',
            [StringComparison]::OrdinalIgnoreCase)) {
        throw "Scratch path escaped output root: $scratchFull"
    }
    if (Test-Path -LiteralPath $scratchFull) {
        $item = Get-Item -LiteralPath $scratchFull -Force
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Scratch path cannot be a reparse point: $scratchFull"
        }
        Remove-Item -LiteralPath $scratchFull -Recurse -Force
    }
}

$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$domainRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot '..\..\..'))
$gradle = if ([string]::IsNullOrWhiteSpace($env:USERPROFILE)) {
    ''
}
else {
    Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1'
}
if ([string]::IsNullOrWhiteSpace($GameRoot)) {
    $programFiles = ${env:ProgramFiles(x86)}
    if ([string]::IsNullOrWhiteSpace($programFiles)) {
        $programFiles = $env:ProgramFiles
    }
    $GameRoot = Join-Path $programFiles `
        'Steam\steamapps\common\ProjectZomboid'
}
if ([string]::IsNullOrWhiteSpace($JdkRoot)) {
    $JdkRoot = Join-Path $domainRoot 'reports\tools\jdk25\jdk-25.0.3+9'
}
if ([string]::IsNullOrWhiteSpace($AsmJar)) {
    $AsmJar = Join-Path $gradle `
        'org.ow2.asm\asm\9.9.1\2ceea6ab43bcae1979b2a6d85fc0ca429877e5ab\asm-9.9.1.jar'
}
if ([string]::IsNullOrWhiteSpace($AsmTreeJar)) {
    $AsmTreeJar = Join-Path $gradle `
        'org.ow2.asm\asm-tree\9.9.1\b6b1b3366296163b4b1f540731aad0a2baa484d8\asm-tree-9.9.1.jar'
}
if ([string]::IsNullOrWhiteSpace($AsmCommonsJar)) {
    $AsmCommonsJar = Join-Path $gradle `
        'org.ow2.asm\asm-commons\9.8\36e4d212970388e5bd2c5180292012502df461bb\asm-commons-9.8.jar'
}
if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
    $OutputRoot = Join-Path $domainRoot `
        'reports\smb-runtime-modular-b4219\core'
}
if ($Version -cnotmatch '^[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}$') {
    throw "Invalid Runtime version: $Version"
}
if ([string]::IsNullOrWhiteSpace($ProfilesPath)) {
    $ProfilesPath = Join-Path $projectRoot 'Development\game-profiles.json'
}

$outputFull = [IO.Path]::GetFullPath($OutputRoot)
[IO.Directory]::CreateDirectory($outputFull) | Out-Null
$buildRoot = Join-Path $outputFull '.build'
Assert-SafeScratch -Scratch $buildRoot -Parent $outputFull
[IO.Directory]::CreateDirectory($buildRoot) | Out-Null

$java = Join-Path $JdkRoot 'bin\java.exe'
$javac = Join-Path $JdkRoot 'bin\javac.exe'
$jarTool = Join-Path $JdkRoot 'bin\jar.exe'
$sourceRoot = Join-Path $projectRoot 'Development\java\src\main\java'
$constantsSource = Join-Path $sourceRoot `
    'com\simbaproduz\smbruntime\SMBRuntimeConstants.java'
$relocatorSource = Join-Path $projectRoot `
    'Development\java\tools\SMBRuntimeRelocator.java'
$moduleHostProbeSource = Join-Path $projectRoot `
    'Development\java\tools\com\simbaproduz\smbruntime\SMBRuntimeModuleHostProbe.java'
$stablePortProbeSource = Join-Path $projectRoot `
    'Development\java\tools\com\simbaproduz\smbruntime\SMBRuntimeStablePortProbe.java'
$symbolExtractorSource = Join-Path $projectRoot `
    'Development\java\tools\SMBRuntimeGameSymbolExtractor.java'
foreach ($required in @($java, $javac, $jarTool, $sourceRoot,
        $constantsSource, $relocatorSource, $AsmJar,
        $AsmTreeJar, $AsmCommonsJar, $moduleHostProbeSource,
        $stablePortProbeSource, $symbolExtractorSource, $ProfilesPath)) {
    if (-not (Test-Path -LiteralPath $required)) {
        throw "Required modular Runtime build input missing: $required"
    }
}

# The certified profile list lives in game-profiles.json and is compiled into
# SMBRuntimeConstants. Both must describe exactly the same profiles.
$profilesDocument = Get-Content -Raw -LiteralPath $ProfilesPath |
    ConvertFrom-Json
if ($profilesDocument.schema -cne 'smb-runtime-game-profiles-v1') {
    throw "Unexpected game profiles schema: $($profilesDocument.schema)"
}
$profiles = @($profilesDocument.profiles)
if ($profiles.Count -lt 1 -or $profiles.Count -gt 16) {
    throw 'Game profiles must list between 1 and 16 profiles.'
}
$constantText = Get-Content -Raw -LiteralPath $constantsSource
# The JAR label and the version the core reports at runtime must be the same.
$constantVersion = [regex]::Match($constantText,
    'static final String VERSION = "(?<v>[0-9]+\.[0-9]+\.[0-9]+)";').Groups['v'].Value
if ($constantVersion -cne $Version) {
    throw "Requested Runtime version $Version differs from SMBRuntimeConstants.VERSION $constantVersion."
}
$constantProfiles = @([regex]::Matches($constantText,
        'new CertifiedProfile\(\s*"(?<build>[^"]+)",\s*"(?<jar>[0-9A-F]{64})",\s*"(?<exposer>[0-9A-F]{64})"\)') |
    ForEach-Object {
        '{0}|{1}|{2}' -f $_.Groups['build'].Value, $_.Groups['jar'].Value,
            $_.Groups['exposer'].Value
    } | Sort-Object)
$declaredProfiles = @($profiles | ForEach-Object {
        if ([string]$_.gameBuild -cnotmatch '^[0-9]{1,4}\.[0-9]{1,4}(\.[0-9]{1,4})?$' -or
                [string]$_.gameJarSha256 -cnotmatch '^[0-9A-F]{64}$' -or
                [string]$_.exposerClassSha256 -cnotmatch '^[0-9A-F]{64}$' -or
                [string]$_.revision -cnotmatch '^[0-9a-f]{10}$' -or
                [int]$_.classMajor -ne 69) {
            throw "Invalid game profile: $($_ | ConvertTo-Json -Compress)"
        }
        '{0}|{1}|{2}' -f $_.gameBuild, $_.gameJarSha256, $_.exposerClassSha256
    } | Sort-Object)
if (($constantProfiles -join "`n") -cne ($declaredProfiles -join "`n")) {
    throw 'SMBRuntimeConstants.CERTIFIED_PROFILES does not match game-profiles.json.'
}

# The core accepts instrumentation only from a bridge JAR whose digest it pins.
if ([string]::IsNullOrWhiteSpace($BridgeJar)) {
    $BridgeJar = Join-Path $projectRoot '..\build\instrument\SMB_Runtime-instrument.jar'
}
$BridgeJar = [IO.Path]::GetFullPath($BridgeJar)
if (-not (Test-Path -LiteralPath $BridgeJar -PathType Leaf)) {
    throw "Instrumentation bridge JAR missing: $BridgeJar (run Build-SMBRuntimeInstrumentBridge.ps1 first)"
}
$bridgeBody = [regex]::Match($constantText,
    'INSTRUMENT_BRIDGE_JAR_SHA256 = Set\.of\((?<body>[^)]*)\)').Groups['body'].Value
$pinnedBridgeHashes = @([regex]::Matches($bridgeBody, '"(?<h>[0-9A-F]{64})"') |
    ForEach-Object { $_.Groups['h'].Value })
$bridgeJarSha256 = Get-Sha256 -Path $BridgeJar
if ($pinnedBridgeHashes.Count -lt 1 -or $pinnedBridgeHashes -cnotcontains $bridgeJarSha256) {
    throw "Bridge JAR $bridgeJarSha256 is not pinned in SMBRuntimeConstants.INSTRUMENT_BRIDGE_JAR_SHA256."
}

# Every certified profile is proven against a real JAR with its exact hash.
$jarCandidates = [Collections.Generic.List[string]]::new()
foreach ($candidate in @($ProfileGameJars) +
        @(Join-Path $GameRoot 'projectzomboid.jar')) {
    if (-not [string]::IsNullOrWhiteSpace($candidate)) {
        $jarCandidates.Add([IO.Path]::GetFullPath($candidate))
    }
}
if (Test-Path -LiteralPath 'C:\PZ_BUILDS' -PathType Container) {
    Get-ChildItem -LiteralPath 'C:\PZ_BUILDS' -Recurse -File `
        -Filter 'projectzomboid.jar' -Depth 4 |
        ForEach-Object { $jarCandidates.Add($_.FullName) }
}
$jarsByHash = @{}
foreach ($candidate in ($jarCandidates | Select-Object -Unique)) {
    if (Test-Path -LiteralPath $candidate -PathType Leaf) {
        $candidateHash = Get-Sha256 -Path $candidate
        if (-not $jarsByHash.ContainsKey($candidateHash)) {
            $jarsByHash[$candidateHash] = $candidate
        }
    }
}
# Keyed by the JAR hash: one build may have more than one certified JAR
# (42.23.0 RC1 and RC2), and each one is proven with its own file.
$profileJars = [ordered]@{}
foreach ($profile in $profiles) {
    if (-not $jarsByHash.ContainsKey([string]$profile.gameJarSha256)) {
        throw "No game JAR found for certified profile $($profile.gameBuild) ($($profile.gameJarSha256)). Pass it with -ProfileGameJars."
    }
    if ($profileJars.Contains([string]$profile.gameJarSha256)) {
        throw "Game JAR $($profile.gameJarSha256) is listed in more than one certified profile."
    }
    $profileJars[[string]$profile.gameJarSha256] =
        $jarsByHash[[string]$profile.gameJarSha256]
}
# Compilation needs only the Kahlua surface, which every certified JAR has.
$gameJar = $profileJars[[string]$profiles[0].gameJarSha256]

# The Host server launcher pin of each certified build must be the CoopMaster
# of that build's real JAR.
$coopPins = @{}
$coopBlock = [regex]::Match($constantText,
    'COOP_MASTER_CLASS_SHA256\s*=\s*Map\.of\((?<body>[^;]*)\);').Groups['body'].Value
if ([string]::IsNullOrWhiteSpace($coopBlock)) {
    throw 'SMBRuntimeConstants.COOP_MASTER_CLASS_SHA256 is missing.'
}
foreach ($match in [regex]::Matches($coopBlock,
        '"(?<build>[0-9]{1,4}\.[0-9]{1,4}(?:\.[0-9]{1,4})?)",\s*"(?<hash>[0-9A-F]{64})"')) {
    $coopPins[$match.Groups['build'].Value] = $match.Groups['hash'].Value
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$coopEvidence = @()
foreach ($profile in $profiles) {
    $build = [string]$profile.gameBuild
    if (-not $coopPins.ContainsKey($build)) {
        throw "No CoopMaster pin for certified profile $build."
    }
    $zip = [IO.Compression.ZipFile]::OpenRead(
        $profileJars[[string]$profile.gameJarSha256])
    try {
        $entry = $zip.GetEntry('zombie/network/CoopMaster.class')
        if ($null -eq $entry) {
            throw "CoopMaster missing in the $build JAR."
        }
        $stream = $entry.Open()
        $memory = [IO.MemoryStream]::new()
        try { $stream.CopyTo($memory) } finally { $stream.Dispose() }
        $sha = [Security.Cryptography.SHA256]::Create()
        try {
            $actual = [BitConverter]::ToString(
                $sha.ComputeHash($memory.ToArray())).Replace('-', '')
        } finally { $sha.Dispose() }
    }
    finally {
        $zip.Dispose()
    }
    if ($actual -cne $coopPins[$build]) {
        throw "CoopMaster pin for $build is $($coopPins[$build]) but the JAR has $actual."
    }
    $coopEvidence += [ordered]@{
        gameBuild = $build
        gameJarSha256 = [string]$profile.gameJarSha256
        coopMasterClassSha256 = $actual
    }
}

$pinned = [ordered]@{
    $AsmJar = '6F3828A215C920059A5EFA2FB55C233D6C54EC5CADCA99CE1B1BDD10077C7DDD'
    $AsmTreeJar = '0F3555096B720B820BBACAB0B515589BEE0200BEE099BDA14C561738AE837BA1'
    $AsmCommonsJar = '3301A1C1CB4C59FCC5292648DAC1D7C5AED4C0F067DFBE88873B8CDFE77404F4'
}
foreach ($entry in $pinned.GetEnumerator()) {
    $actual = Get-Sha256 -Path $entry.Key
    if ($actual -cne $entry.Value) {
        throw "Pinned modular Runtime input mismatch: $($entry.Key)"
    }
}

$runtimeBaseNames = @(
    'SMBRuntimeAgent',
    'SMBRuntimeConstants',
    'SMBRuntimeCoop',
    'SMBRuntimeGameProfiles',
    'SMBRuntimeHash',
    'SMBRuntimeJson',
    'SMBRuntimeLateTargets',
    'SMBRuntimeLuaBridge',
    'SMBRuntimeModuleDescriptorV2',
    'SMBRuntimeModuleDiscovery',
    'SMBRuntimeModulesV2',
    'SMBRuntimeOfflineDispatcher',
    'SMBRuntimeReport',
    'SMBRuntimeTargetSources',
    'SMBRuntimeTransformer',
    'SMBRuntimeV2Dispatcher'
)
$sourcePackage = Join-Path $sourceRoot 'com\simbaproduz\smbruntime'
$sources = @(
    $runtimeBaseNames | ForEach-Object {
        Join-Path $sourcePackage ($_ + '.java')
    }
    Get-ChildItem -LiteralPath (Join-Path $sourcePackage 'api\v2') `
        -File -Filter '*.java' | Sort-Object FullName |
        ForEach-Object FullName
)
if ($sources.Count -eq 0) {
    throw 'Runtime Java sources are missing.'
}
$classes = Join-Path $buildRoot 'classes'
$toolClasses = Join-Path $buildRoot 'tool-classes'
$moduleHostProbeClasses = Join-Path $buildRoot 'module-host-probe-classes'
$stablePortProbeClasses = Join-Path $buildRoot 'stable-port-probe-classes'
[IO.Directory]::CreateDirectory($classes) | Out-Null
[IO.Directory]::CreateDirectory($toolClasses) | Out-Null
[IO.Directory]::CreateDirectory($moduleHostProbeClasses) | Out-Null
[IO.Directory]::CreateDirectory($stablePortProbeClasses) | Out-Null
& $javac -encoding UTF-8 --release 25 -Xlint:all `
    -classpath "$gameJar;$AsmJar;$AsmTreeJar" `
    -d $classes @sources
if ($LASTEXITCODE -ne 0) {
    throw "Runtime compilation failed: $LASTEXITCODE"
}
& $javac -encoding UTF-8 --release 25 -Xlint:all `
    -classpath "$AsmJar;$AsmCommonsJar" `
    -d $toolClasses $relocatorSource $symbolExtractorSource
if ($LASTEXITCODE -ne 0) {
    throw "Runtime relocator compilation failed: $LASTEXITCODE"
}
# The core verifies these game symbols against the running JAR at startup.
$symbolsFile = Join-Path $buildRoot 'game-symbols.txt'
$symbolExtraction = & $java -classpath $toolClasses `
    SMBRuntimeGameSymbolExtractor $classes $symbolsFile 2>&1
if ($LASTEXITCODE -ne 0 -or ($symbolExtraction -join "`n") `
        -notmatch 'SMB_RUNTIME_GAME_SYMBOLS_PASS') {
    throw "Runtime game symbol extraction failed: $($symbolExtraction -join "`n")"
}
function New-CoreJar {
    param(
        [Parameter(Mandatory = $true)][string]$Label,
        [Parameter(Mandatory = $true)][string]$Destination
    )
    $root = Join-Path $buildRoot $Label
    $unrelocated = Join-Path $root 'unrelocated'
    $staging = Join-Path $root 'staging'
    [IO.Directory]::CreateDirectory($unrelocated) | Out-Null
    [IO.Directory]::CreateDirectory($staging) | Out-Null
    $sourcePackage = Join-Path $classes 'com\simbaproduz\smbruntime'
    $destinationPackage = Join-Path $unrelocated `
        'com\simbaproduz\smbruntime'
    [IO.Directory]::CreateDirectory($destinationPackage) | Out-Null
    foreach ($baseName in $runtimeBaseNames) {
        $main = Join-Path $sourcePackage ($baseName + '.class')
        if (-not (Test-Path -LiteralPath $main -PathType Leaf)) {
            throw "Runtime class missing: $baseName"
        }
        Copy-Item -LiteralPath $main -Destination $destinationPackage
        Get-ChildItem -LiteralPath $sourcePackage -File `
                -Filter "$baseName`$*.class" | ForEach-Object {
            Copy-Item -LiteralPath $_.FullName `
                -Destination $destinationPackage
        }
    }
    $apiSource = Join-Path $sourcePackage 'api'
    $apiDestination = Join-Path $destinationPackage 'api'
    Copy-Item -LiteralPath $apiSource -Destination $apiDestination `
        -Recurse

    Push-Location -LiteralPath $unrelocated
    try {
        & $jarTool --extract --file $AsmJar
        if ($LASTEXITCODE -ne 0) {
            throw 'Unable to expand ASM core.'
        }
        & $jarTool --extract --file $AsmTreeJar
        if ($LASTEXITCODE -ne 0) {
            throw 'Unable to expand ASM tree.'
        }
    }
    finally {
        Pop-Location
    }
    foreach ($remove in @(
            (Join-Path $unrelocated 'META-INF'),
            (Join-Path $unrelocated 'module-info.class'))) {
        if (Test-Path -LiteralPath $remove) {
            $item = Get-Item -LiteralPath $remove -Force
            if ($item.PSIsContainer) {
                Remove-Item -LiteralPath $remove -Recurse -Force
            }
            else {
                Remove-Item -LiteralPath $remove -Force
            }
        }
    }

    $relocation = & $java `
        -classpath "$toolClasses;$AsmJar;$AsmCommonsJar" `
        SMBRuntimeRelocator $unrelocated $staging 2>&1
    if ($LASTEXITCODE -ne 0 -or ($relocation -join "`n") `
            -notmatch 'SMB_RUNTIME_RELOCATION_PASS') {
        throw "Runtime relocation failed: $($relocation -join "`n")"
    }
    if (Test-Path -LiteralPath (Join-Path $staging `
            'org\objectweb\asm')) {
        throw 'Public ASM namespace survived Runtime relocation.'
    }
    $symbolsTarget = Join-Path $staging 'META-INF\smb-runtime'
    [IO.Directory]::CreateDirectory($symbolsTarget) | Out-Null
    Copy-Item -LiteralPath $symbolsFile `
        -Destination (Join-Path $symbolsTarget 'game-symbols.txt')
    $manifest = Join-Path $root 'MANIFEST.MF'
    $manifestText = @"
Manifest-Version: 1.0
Premain-Class: com.simbaproduz.smbruntime.SMBRuntimeAgent
Can-Redefine-Classes: false
Can-Retransform-Classes: false
Implementation-Title: SMB Runtime
Implementation-Version: $Version
Implementation-Vendor-Id: com.simbaproduz
SMB-Runtime-Core: true

"@
    [IO.File]::WriteAllText($manifest, $manifestText,
        [Text.UTF8Encoding]::new($false))
    & $jarTool --create --file $Destination `
        --date=2000-01-01T00:00:00Z --manifest $manifest `
        -C $staging .
    if ($LASTEXITCODE -ne 0) {
        throw "Runtime packaging failed: $LASTEXITCODE"
    }
    return [ordered]@{
        jar = $Destination
        sha256 = Get-Sha256 -Path $Destination
        relocation = ($relocation -join "`n").Trim()
    }
}

$candidate = Join-Path $outputFull 'SMB_Runtime-core.jar'
$repro = Join-Path $buildRoot 'SMB_Runtime-core-repro.jar'
$primaryResult = New-CoreJar -Label 'primary' -Destination $candidate
$reproResult = New-CoreJar -Label 'repro' -Destination $repro
if ($primaryResult.sha256 -cne $reproResult.sha256) {
    throw 'Modular Runtime core build is not reproducible.'
}

$entries = @(& $jarTool --list --file $candidate)
if ($LASTEXITCODE -ne 0) {
    throw 'Unable to inspect modular Runtime core.'
}
$forbiddenPattern = 'SMBRuntime(Bindings|Hooks|LifecycleHooks|PublicServices|BindingProbe|ClassVerify|OfflineProbe)\.class$|SMBRuntimeModules\.class$'
$forbidden = @($entries | Where-Object {
    $_ -match '^com/simbaproduz/(treescale|tattoostudio)/' -or
    $_ -match $forbiddenPattern -or
    $_ -match '^com/simbaproduz/smbruntime/api/SMBRuntime.*\.class$' })
if ($forbidden.Count -ne 0) {
    throw "Leaf or probe classes leaked into Runtime: $($forbidden -join ',')"
}
$apiEntries = @($entries | Where-Object {
    $_ -match '^com/simbaproduz/smbruntime/api/.+\.class$' })
if ($apiEntries.Count -lt 3) {
    throw 'Runtime module API is missing from the core JAR.'
}
$apiV1Entries = @($entries | Where-Object {
    $_ -match '^com/simbaproduz/smbruntime/api/SMBRuntime.*\.class$' })
if ($apiV1Entries.Count -ne 0) {
    throw "Legacy Runtime API leaked into generic core: $($apiV1Entries -join ',')"
}
$probeCompile = & $javac -encoding UTF-8 --release 25 -Xlint:all -Werror `
    -classpath "$candidate;$gameJar" -d $moduleHostProbeClasses `
    $moduleHostProbeSource 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "Runtime module host probe compilation failed: `
        $($probeCompile -join "`n")"
}
$moduleHostProbe = & $java `
    -classpath "$moduleHostProbeClasses;$candidate;$gameJar" `
    com.simbaproduz.smbruntime.SMBRuntimeModuleHostProbe $gameJar 2>&1
if ($LASTEXITCODE -ne 0 -or ($moduleHostProbe -join "`n") `
        -notmatch 'SMB_RUNTIME_MODULE_HOST_PROBE_PASS') {
    throw "Runtime module host probe failed: $($moduleHostProbe -join "`n")"
}
# The probe uses the public ASM to build host-target variants; the core under
# test keeps its own relocated copy.
$probeClasspath = "$stablePortProbeClasses;$candidate;$AsmJar;$AsmTreeJar"
& $javac -encoding UTF-8 --release 25 -Xlint:all -Werror `
    -classpath "$candidate;$gameJar;$AsmJar;$AsmTreeJar" `
    -d $stablePortProbeClasses $stablePortProbeSource
if ($LASTEXITCODE -ne 0) {
    throw "Runtime Stable port probe compilation failed: $LASTEXITCODE"
}
function Invoke-StablePortProbe {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)
    $output = & $java -classpath $probeClasspath `
        com.simbaproduz.smbruntime.SMBRuntimeStablePortProbe @Arguments 2>&1
    if ($LASTEXITCODE -ne 0 -or ($output -join "`n") `
            -notmatch 'SMB_RUNTIME_STABLE_PORT_PROBE_PASS') {
        throw "Runtime port probe failed ($($Arguments[0])): $($output -join "`n")"
    }
    return ($output -join "`n").Trim()
}
$profileEvidence = @()
foreach ($profile in $profiles) {
    $profileJar = $profileJars[[string]$profile.gameJarSha256]
    $profileEvidence += [ordered]@{
        gameBuild = [string]$profile.gameBuild
        branch = [string]$profile.branch
        revision = [string]$profile.revision
        gameJarSha256 = [string]$profile.gameJarSha256
        exposerClassSha256 = [string]$profile.exposerClassSha256
        classMajor = [int]$profile.classMajor
        provenJar = $profileJar
        probe = Invoke-StablePortProbe -Arguments @('certified', $profileJar,
            [string]$profile.gameJarSha256,
            [string]$profile.exposerClassSha256, [string]$profile.gameBuild)
    }
}
# Structural admission is proven on a copy of the newest certified JAR whose
# host target differs in bytes but not in shape.
$variantBase = $profileJars[[string]$profiles[-1].gameJarSha256]
$variantRoot = Join-Path $buildRoot 'probe-variants'
$structuralEvidence = [ordered]@{}
foreach ($scenario in @('structural', 'unknown', 'broken')) {
    $structuralEvidence[$scenario] = Invoke-StablePortProbe -Arguments @(
        $scenario, $variantBase, (Join-Path $variantRoot $scenario))
}

$evidence = [ordered]@{
    schema = 'smb-runtime-modular-core-build-v2'
    pass = $true
    version = $Version
    runtimeProtocol = 2
    moduleProtocol = 2
    supportedModuleProtocols = @(2)
    output = $candidate
    sha256 = $primaryResult.sha256
    reproduciblePass = $true
    leafClasses = 0
    apiEntries = $apiEntries
    classEntries = @($entries | Where-Object { $_.EndsWith('.class') })
    sourceManifest = @($sources | ForEach-Object {
        [ordered]@{
            relative = $_.Substring($sourceRoot.Length + 1).Replace('\', '/')
            sha256 = Get-Sha256 -Path $_
        }
    })
    gameProfilesPath = $ProfilesPath
    gameProfilesSha256 = Get-Sha256 -Path $ProfilesPath
    compileGameJar = $gameJar
    certifiedProfiles = $profileEvidence
    structuralProbes = $structuralEvidence
    hostTarget = 'zombie/Lua/LuaManager$Exposer'
    coopTarget = [ordered]@{
        target = 'zombie/network/CoopMaster.launchServer'
        pins = $coopEvidence
    }
    instrumentBridge = [ordered]@{
        jar = $BridgeJar
        sha256 = $bridgeJarSha256
        pinned = $pinnedBridgeHashes
    }
    gameSymbols = [ordered]@{
        resource = 'META-INF/smb-runtime/game-symbols.txt'
        sha256 = Get-Sha256 -Path $symbolsFile
        lines = @(Get-Content -LiteralPath $symbolsFile |
            Where-Object { $_ -ne '' })
    }
    javaVersion = Get-NativeVersion -Executable $java
    relocation = $primaryResult.relocation
    moduleHostProbe = ($moduleHostProbe -join "`n").Trim()
}
$evidence | ConvertTo-Json -Depth 7 | Set-Content -Encoding UTF8 `
    -LiteralPath (Join-Path $outputFull 'build-evidence.json')
Write-Output "SMB_RUNTIME_MODULAR_CORE_BUILD_PASS jar=$candidate sha256=$($primaryResult.sha256)"
