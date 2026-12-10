param(
    [string]$Action = 'Audit',
    [ValidateSet('Client', 'Dedicated')]
    [string]$Target = 'Client',
    [string]$GameRoot = '',
    [string]$RuntimeRoot = '',
    [string]$StateRoot = '',
    [string]$ReportPath = '',
    [string[]]$SteamRoot = @(),
    [ValidateSet('Keep', 'On', 'Off')]
    [string]$InstrumentBridge = 'Keep',
    [ValidateSet('Keep', 'On', 'Off')]
    [string]$Mods3D = 'Keep'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (@('Audit', 'Status', 'Uninstall') -notcontains $Action) {
    throw ('SMB Runtime is discontinued; nothing to install. This script only removes SMB Runtime: run ' +
        'UNINSTALL.cmd (or Remove-SMBRuntime.ps1 -Action Uninstall). Refused action: ' + $Action +
        '. Nothing was changed.')
}

$SMB_RUNTIME_GAME_APP_ID = '108600'
$SMB_RUNTIME_BOOTSTRAP_SHA256 = 'E71976E5E9C41E57AD78185557BB96295DBC505D1198E7C421C536B2110C1EC5'
$SMB_RUNTIME_BOOTSTRAP_VERSION = '0.7.0'
$SMB_RUNTIME_BOOTSTRAP_RELATIVE = '42\media\java\bootstrap\SMB_Runtime-bootstrap.jar'
$SMB_RUNTIME_BOOTSTRAP_SIDECAR_RELATIVE = '42\media\java\bootstrap\SMB_Runtime-bootstrap.jar.sha256'
$SMB_RUNTIME_CORE_RELATIVE = '42\media\java\core'
$SMB_RUNTIME_CORE_JAR_NAME = 'SMB_Runtime-core.jar'
$SMB_RUNTIME_CORE_MANIFEST_NAME = 'core-manifest.json'
$SMB_RUNTIME_CORE_SIGNATURE_NAME = 'core-manifest.sig'
$SMB_RUNTIME_CORE_MANIFEST_V2_NAME = 'core-manifest-v2.json'
$SMB_RUNTIME_CORE_SIGNATURE_V2_NAME = 'core-manifest-v2.sig'
$SMB_RUNTIME_CONFIG_SCHEMA = 'smb-runtime-bootstrap-config-v2'
$SMB_RUNTIME_CORE_SCHEMA = 'smb-runtime-core-manifest-v1'
$SMB_RUNTIME_CORE_SCHEMA_V2 = 'smb-runtime-core-manifest-v2'
$SMB_RUNTIME_GAME_PROFILE_LIMIT = 16
$SMB_RUNTIME_PRODUCT_ID = 'com.simbaproduz.smb-runtime'
$SMB_RUNTIME_INSTALLATIONS_SCHEMA = 'smb-runtime-installations-v1'
$SMB_RUNTIME_APPLICATION_CLASS_LOADER = 'com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader'
$SMB_RUNTIME_INSTRUMENT_RELATIVE = '42\media\java\instrument'
$SMB_RUNTIME_INSTRUMENT_DLL_NAME = 'SMB_Runtime-instrument.dll'
$SMB_RUNTIME_INSTRUMENT_JAR_NAME = 'SMB_Runtime-instrument.jar'
$SMB_RUNTIME_INSTRUMENT_DLL_SHA256 = '31CF7AF0696EAD5B3676AADCAA211C71A48CE7B6A0B826F71A9AEB7FCD5A7090'
$SMB_RUNTIME_INSTRUMENT_JAR_SHA256 = '5750F47927868A1F6ED9BEF2161BC7DA799EEB13756DD651374BBBA265377E5D'
$SMB_RUNTIME_RECEIPT_BRIDGE_FIELDS = @('instrumentBridge', 'instrumentDllSha256', 'instrumentJarSha256')
$SMB_RUNTIME_RECEIPT_MODS3D_FIELDS = @('instrumentBridge', 'instrumentDllSha256', 'instrumentJarSha256', 'mods3D')
$SMB_RUNTIME_WMI_TIMEOUT_ARGUMENT = '-Doshi.util.wmi.timeout=5000'
$SMB_RUNTIME_DEDICATED_BRIDGE_FOLDER = 'instrument-dedicated'
$SMB_RUNTIME_RECEIPT_DEDICATED_BRIDGE_FIELDS = @('instrumentBridge', 'instrumentJarSha256')
$SMB_RUNTIME_SERVER_BAT_LAUNCHER = 'ProjectZomboidServer.bat'
$SMB_RUNTIME_STEAM_DEDICATED_LAUNCHER = 'StartServer64.bat'
$SMB_RUNTIME_STEAM_DEDICATED_COMPANIONS = @('StartServer64_nosteam.bat')
$SMB_RUNTIME_STEAM_DEDICATED_FOLDER = 'Project Zomboid Dedicated Server'
$SMB_RUNTIME_DEDICATED_LAUNCHER_NAMES = @($SMB_RUNTIME_SERVER_BAT_LAUNCHER, $SMB_RUNTIME_STEAM_DEDICATED_LAUNCHER)
$SMB_RUNTIME_RECEIPT_COMPANION_FIELD = 'companionLaunchers'
$SMB_RUNTIME_ASCII_BOOTSTRAP_PREFIX = 'SIMBAproduz-SMB_Runtime-'
$script:SMBRuntimeAlternateBridgeDllPaths = @()
$script:SMBRuntimeAlternateServerBridgeJarPaths = @()

function Get-SMBRuntimeFullPath {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    if ([string]::IsNullOrWhiteSpace($PathValue) -or $PathValue -match '["\r\n]') {
        throw "Unsafe or empty path: $PathValue"
    }
    $full = [IO.Path]::GetFullPath($PathValue)
    $root = [IO.Path]::GetPathRoot($full)
    if ($full.Length -gt $root.Length) {
        return $full.TrimEnd('\')
    }
    return $root
}

function Get-SMBRuntimeCanonicalPath {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $full = Get-SMBRuntimeFullPath $PathValue
    $missing = [Collections.Generic.List[string]]::new()
    $cursor = $full
    while (-not (Test-Path -LiteralPath $cursor)) {
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            throw "No existing parent for canonical path: $full"
        }
        $missing.Insert(0, (Split-Path -Leaf $cursor))
        $cursor = $parent
    }
    $item = Get-Item -LiteralPath $cursor -Force
    if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw "Reparse point is not accepted in canonical path: $cursor"
    }
    $canonical = Get-SMBRuntimeFullPath ([string]$item.FullName)
    foreach ($segment in @($missing)) {
        $canonical = Get-SMBRuntimeFullPath (Join-Path $canonical $segment)
    }
    return $canonical
}

function Write-SMBRuntimeCommandLine {
    param(
        [Parameter(Mandatory = $true)][string]$Label,
        [Parameter(Mandatory = $true)][string]$Command
    )
    [Console]::Out.WriteLine($Label + ' ' + $Command)
}

function Test-SMBRuntimePathOverlap {
    param(
        [Parameter(Mandatory = $true)][string]$FirstPath,
        [Parameter(Mandatory = $true)][string]$SecondPath
    )
    $first = Get-SMBRuntimeFullPath $FirstPath
    $second = Get-SMBRuntimeFullPath $SecondPath
    return $first.Equals($second, [StringComparison]::OrdinalIgnoreCase) -or
        $first.StartsWith($second + '\', [StringComparison]::OrdinalIgnoreCase) -or
        $second.StartsWith($first + '\', [StringComparison]::OrdinalIgnoreCase)
}

function Get-SMBRuntimeStateLockName {
    param([Parameter(Mandatory = $true)][string]$StateRootValue)
    $bytes = [Text.UTF8Encoding]::new($false).GetBytes(
        (Get-SMBRuntimeCanonicalPath $StateRootValue).ToLowerInvariant())
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $digest = $sha.ComputeHash($bytes)
    }
    finally {
        $sha.Dispose()
    }
    return 'Local\SMB_Runtime_' + ([BitConverter]::ToString($digest) -replace '-', '')
}

function Enter-SMBRuntimeStateLock {
    param(
        [Parameter(Mandatory = $true)][string]$StateRootValue,
        [int]$TimeoutMilliseconds = 30000,
        [bool]$CreateLockParent = $false
    )
    $created = $false
    $name = Get-SMBRuntimeStateLockName $StateRootValue
    $mutex = [Threading.Mutex]::new($false, $name, [ref]$created)
    $acquired = $false
    $lockStream = $null
    $lockPath = $null
    $lockPathCreated = $false
    try {
        try {
            $acquired = $mutex.WaitOne($TimeoutMilliseconds)
        }
        catch [Threading.AbandonedMutexException] {
            $acquired = $true
        }
        if (-not $acquired) {
            throw "Another SMB Runtime setup transaction is active for StateRoot: $StateRootValue"
        }
        $stateRootFull = Get-SMBRuntimeCanonicalPath $StateRootValue
        if (Test-Path -LiteralPath $stateRootFull -PathType Leaf) {
            throw "StateRoot is a file, not a directory: $stateRootFull"
        }
        if ($CreateLockParent -and
                (Test-Path -LiteralPath $stateRootFull -PathType Container)) {
            $lockPath = Join-Path $stateRootFull '.smb-runtime.state.lock'
        }
        elseif ($CreateLockParent) {
            $parent = Split-Path -Parent $stateRootFull
            while (-not (Test-Path -LiteralPath $parent -PathType Container)) {
                $nextParent = Split-Path -Parent $parent
                if ([string]::IsNullOrWhiteSpace($nextParent) -or
                        $nextParent -eq $parent) {
                    throw "No existing parent for StateRoot lock: $stateRootFull"
                }
                $parent = $nextParent
            }
            Assert-SMBRuntimeSafeExistingChain $parent
            $digestBytes = [Text.UTF8Encoding]::new($false).GetBytes(
                $stateRootFull.ToLowerInvariant())
            $digest = [Security.Cryptography.SHA256]::Create()
            try { $digestBytes = $digest.ComputeHash($digestBytes) }
            finally { $digest.Dispose() }
            $suffix = ([BitConverter]::ToString($digestBytes) -replace '-', '')
            $lockPath = Join-Path $parent ('.SMB_Runtime_' + $suffix + '.state.lock')
        }
        if ($null -ne $lockPath) {
            if (Test-Path -LiteralPath $lockPath -PathType Container) {
                throw "State lock path is a directory: $lockPath"
            }
            $lockPathExisted = Test-Path -LiteralPath $lockPath -PathType Leaf
            $lockStream = [IO.File]::Open($lockPath, [IO.FileMode]::OpenOrCreate,
                [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
            $lockPathCreated = -not $lockPathExisted
        }
        return [pscustomobject]@{
            mutex = $mutex
            acquired = $true
            name = $name
            lockStream = $lockStream
            lockPath = $lockPath
            lockPathCreated = $lockPathCreated
        }
    }
    catch {
        if ($null -ne $lockStream) { $lockStream.Dispose() }
        if ($lockPathCreated -and $null -ne $lockPath) {
            Remove-Item -LiteralPath $lockPath -Force -ErrorAction SilentlyContinue
        }
        if ($acquired) { try { $mutex.ReleaseMutex() } catch {} }
        $mutex.Dispose()
        throw
    }
}

function Exit-SMBRuntimeStateLock {
    param([object]$Lock)
    if ($null -eq $Lock) {
        return
    }
    try {
        try { if ($null -ne $Lock.lockStream) { $Lock.lockStream.Dispose() } } catch {}
        if ([bool]$Lock.lockPathCreated -and $null -ne $Lock.lockPath) {
            try {
                Remove-Item -LiteralPath ([string]$Lock.lockPath) -Force `
                    -ErrorAction SilentlyContinue
            }
            catch {}
        }
        if ([bool]$Lock.acquired) {
            try { $Lock.mutex.ReleaseMutex() } catch {}
            $Lock.acquired = $false
        }
    }
    finally {
        try { $Lock.mutex.Dispose() } catch {}
    }
}

function Assert-SMBRuntimeReportPathSafe {
    param(
        [string]$Candidate,
        [string[]]$ProtectedPaths = @()
    )
    if ([string]::IsNullOrWhiteSpace($Candidate)) {
        return $null
    }
    $full = Get-SMBRuntimeFullPath $Candidate
    if (Test-Path -LiteralPath $full -PathType Container) {
        throw "ReportPath must be a file path, not a directory: $full"
    }
    Assert-SMBRuntimeSafeExistingChain $full
    foreach ($protected in @($ProtectedPaths)) {
        if (-not [string]::IsNullOrWhiteSpace($protected) -and
                (Test-SMBRuntimePathOverlap -FirstPath $full -SecondPath $protected)) {
            throw "ReportPath overlaps a protected setup path: $full"
        }
    }
    return $full
}

function Get-SMBRuntimeSha256 {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $stream = [IO.File]::Open($PathValue, [IO.FileMode]::Open,
        [IO.FileAccess]::Read, [IO.FileShare]::Read)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($stream)) -replace '-', '')
    }
    finally {
        $sha.Dispose()
        $stream.Dispose()
    }
}

function ConvertFrom-SMBRuntimeJson {
    param([Parameter(Mandatory = $true)][AllowEmptyString()][string]$Text)
    $command = Get-Command ConvertFrom-Json -ErrorAction Stop
    if ($command.Parameters.ContainsKey('DateKind')) {
        return ConvertFrom-Json -InputObject $Text -DateKind String
    }
    return ConvertFrom-Json -InputObject $Text
}

function Assert-SMBRuntimeSafeExistingChain {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $full = [IO.Path]::GetFullPath($PathValue)
    $cursor = $full
    while (-not (Test-Path -LiteralPath $cursor)) {
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            throw "No existing parent for path: $full"
        }
        $cursor = $parent
    }
    while (-not [string]::IsNullOrWhiteSpace($cursor)) {
        $item = Get-Item -LiteralPath $cursor -Force
        if (($item.Attributes -band [IO.FileAttributes]::ReparsePoint) -ne 0) {
            throw "Reparse points are not accepted in the setup path: $cursor"
        }
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            break
        }
        $cursor = $parent
    }
}

function Test-SMBRuntimeModRoot {
    param([Parameter(Mandatory = $true)][string]$Candidate)
    try {
        $full = Get-SMBRuntimeFullPath $Candidate
        $modInfo = Join-Path $full '42\mod.info'
        if (-not (Test-Path -LiteralPath $modInfo -PathType Leaf)) {
            return $false
        }
        $text = [IO.File]::ReadAllText($modInfo)
        return [regex]::IsMatch($text, '(?mi)^id=SMB_Runtime\s*$')
    }
    catch {
        return $false
    }
}

function Resolve-SMBRuntimeRoot {
    param([string]$ExplicitRoot)
    if (-not [string]::IsNullOrWhiteSpace($ExplicitRoot)) {
        $explicit = Get-SMBRuntimeFullPath $ExplicitRoot
        if (-not (Test-SMBRuntimeModRoot $explicit)) {
            throw "RuntimeRoot is not an SMB Runtime mod root: $explicit"
        }
        Assert-SMBRuntimeSafeExistingChain $explicit
        return $explicit
    }

    $found = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    $cursor = [IO.Path]::GetFullPath($PSScriptRoot).TrimEnd('\')
    for ($depth = 0; $depth -lt 8; $depth++) {
        if (Test-SMBRuntimeModRoot $cursor) {
            $null = $found.Add($cursor)
        }
        $nested = Join-Path $cursor 'Contents\mods\SMB_Runtime'
        if (Test-SMBRuntimeModRoot $nested) {
            $null = $found.Add((Get-SMBRuntimeFullPath $nested))
        }
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            break
        }
        $cursor = $parent
    }
    $candidates = @($found | Sort-Object)
    if ($candidates.Count -ne 1) {
        throw "SMB Runtime discovery requires exactly one script-layout candidate; found=$($candidates.Count). Supply -RuntimeRoot explicitly."
    }
    Assert-SMBRuntimeSafeExistingChain $candidates[0]
    return $candidates[0]
}

function Get-SMBRuntimeSteamRoots {
    param([string[]]$ExplicitRoots = @())
    $roots = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    if (@($ExplicitRoots).Count -gt 0) {
        foreach ($explicitRoot in @($ExplicitRoots)) {
            $full = Get-SMBRuntimeFullPath $explicitRoot
            if (-not (Test-Path -LiteralPath $full -PathType Container)) {
                throw "SteamRoot does not exist: $full"
            }
            Assert-SMBRuntimeSafeExistingChain $full
            $null = $roots.Add($full)
        }
        return @($roots | Sort-Object)
    }
    $registryCandidates = @(
        @{ Path = 'HKCU:\Software\Valve\Steam'; Names = @('SteamPath', 'InstallPath') },
        @{ Path = 'HKLM:\SOFTWARE\WOW6432Node\Valve\Steam'; Names = @('InstallPath', 'SteamPath') },
        @{ Path = 'HKLM:\SOFTWARE\Valve\Steam'; Names = @('InstallPath', 'SteamPath') }
    )
    foreach ($candidate in $registryCandidates) {
        try {
            $value = Get-ItemProperty -LiteralPath $candidate.Path -ErrorAction Stop
            foreach ($name in $candidate.Names) {
                if ($value.PSObject.Properties.Name -contains $name) {
                    $raw = [string]$value.$name
                    if (-not [string]::IsNullOrWhiteSpace($raw) -and
                            (Test-Path -LiteralPath $raw -PathType Container)) {
                        $null = $roots.Add((Get-SMBRuntimeFullPath $raw))
                    }
                }
            }
        }
        catch {
        }
    }

    $uninstallCandidates = @(
        'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Steam App 108600',
        'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\Steam App 108600',
        'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\Steam App 108600'
    )
    foreach ($key in $uninstallCandidates) {
        try {
            $value = Get-ItemProperty -LiteralPath $key -ErrorAction Stop
            $location = [string]$value.InstallLocation
            if (-not [string]::IsNullOrWhiteSpace($location) -and
                    (Test-Path -LiteralPath $location -PathType Container)) {
                $game = Get-SMBRuntimeFullPath $location
                $steamApps = Split-Path -Parent (Split-Path -Parent $game)
                $steamRoot = Split-Path -Parent $steamApps
                if (Test-Path -LiteralPath $steamRoot -PathType Container) {
                    $null = $roots.Add((Get-SMBRuntimeFullPath $steamRoot))
                }
            }
        }
        catch {
        }
    }
    return @($roots | Sort-Object)
}

function Get-SMBRuntimeSteamLibraries {
    param([string[]]$SteamRoots)
    $libraries = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    foreach ($steamRoot in $SteamRoots) {
        $null = $libraries.Add($steamRoot)
        $vdf = Join-Path $steamRoot 'steamapps\libraryfolders.vdf'
        if (-not (Test-Path -LiteralPath $vdf -PathType Leaf)) {
            continue
        }
        $text = [IO.File]::ReadAllText($vdf)
        foreach ($match in [regex]::Matches($text, '"path"\s*"(?<path>(?:\\.|[^"\\])*)"')) {
            $raw = $match.Groups['path'].Value -replace '\\\\', '\'
            if (-not [string]::IsNullOrWhiteSpace($raw) -and
                    (Test-Path -LiteralPath $raw -PathType Container)) {
                $null = $libraries.Add((Get-SMBRuntimeFullPath $raw))
            }
        }
    }
    return @($libraries | Sort-Object)
}

function Get-SMBRuntimeDedicatedLayout {
    param([Parameter(Mandatory = $true)][string]$RootValue)
    $root = Get-SMBRuntimeFullPath $RootValue
    if (Test-Path -LiteralPath (Join-Path $root $SMB_RUNTIME_SERVER_BAT_LAUNCHER) -PathType Leaf) {
        return [ordered]@{
            layout = 'server-bat'
            launcherName = $SMB_RUNTIME_SERVER_BAT_LAUNCHER
            gameJarRelative = 'projectzomboid.jar'
            companionNames = @()
            rewriteLibraryPath = $true
        }
    }
    if (Test-Path -LiteralPath (Join-Path $root $SMB_RUNTIME_STEAM_DEDICATED_LAUNCHER) -PathType Leaf) {
        return [ordered]@{
            layout = 'steam-dedicated'
            launcherName = $SMB_RUNTIME_STEAM_DEDICATED_LAUNCHER
            gameJarRelative = 'java\projectzomboid.jar'
            companionNames = @($SMB_RUNTIME_STEAM_DEDICATED_COMPANIONS | Where-Object {
                Test-Path -LiteralPath (Join-Path $root $_) -PathType Leaf
            })
            rewriteLibraryPath = $false
        }
    }
    return $null
}

function Resolve-SMBRuntimeGameRoot {
    param(
        [string]$ExplicitRoot,
        [Parameter(Mandatory = $true)][string]$TargetValue
    )
    if (-not [string]::IsNullOrWhiteSpace($ExplicitRoot)) {
        $explicit = Get-SMBRuntimeFullPath $ExplicitRoot
        if ($TargetValue -eq 'Client') {
            if (-not (Test-Path -LiteralPath (Join-Path $explicit 'ProjectZomboid64.json') -PathType Leaf)) {
                throw "Selected game root has no ProjectZomboid64.json`: $explicit"
            }
        }
        elseif ($null -eq (Get-SMBRuntimeDedicatedLayout $explicit)) {
            throw ("Selected game root has no StartServer64.bat and no ProjectZomboidServer.bat: $explicit. " +
                'What to do: run UNINSTALL.cmd -Target Dedicated -GameRoot with the folder that has StartServer64.bat ' +
                '(the Steam dedicated server, usually ...\steamapps\common\Project Zomboid Dedicated Server) ' +
                'or the folder that has ProjectZomboidServer.bat. Nothing was changed.')
        }
        Assert-SMBRuntimeSafeExistingChain $explicit
        return $explicit
    }

    $steamRoots = @(Get-SMBRuntimeSteamRoots -ExplicitRoots $SteamRoot)
    $libraries = @(Get-SMBRuntimeSteamLibraries -SteamRoots $steamRoots)
    $found = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    foreach ($library in $libraries) {
        $candidate = Join-Path $library 'steamapps\common\ProjectZomboid'
        $launcherName = if ($TargetValue -eq 'Client') {
            'ProjectZomboid64.json'
        } else { $SMB_RUNTIME_SERVER_BAT_LAUNCHER }
        if ((Test-Path -LiteralPath (Join-Path $candidate $launcherName) -PathType Leaf) -and
                (Test-Path -LiteralPath (Join-Path $candidate 'projectzomboid.jar') -PathType Leaf)) {
            $null = $found.Add((Get-SMBRuntimeFullPath $candidate))
        }
        if ($TargetValue -ne 'Client') {
            $serverCandidate = Join-Path $library ('steamapps\common\' +
                $SMB_RUNTIME_STEAM_DEDICATED_FOLDER)
            if ((Test-Path -LiteralPath (Join-Path $serverCandidate `
                        $SMB_RUNTIME_STEAM_DEDICATED_LAUNCHER) -PathType Leaf) -and
                    (Test-Path -LiteralPath (Join-Path $serverCandidate `
                        'java\projectzomboid.jar') -PathType Leaf)) {
                $null = $found.Add((Get-SMBRuntimeFullPath $serverCandidate))
            }
        }
    }
    $candidates = @($found | Sort-Object)
    if ($candidates.Count -ne 1) {
        if ($TargetValue -eq 'Client') {
            throw "Steam discovery requires exactly one Project Zomboid root; found=$($candidates.Count). Supply -GameRoot explicitly."
        }
        $listed = if ($candidates.Count -gt 0) { ' (' + ($candidates -join '; ') + ')' } else { '' }
        throw ("Steam discovery requires exactly one Project Zomboid dedicated server root; found=$($candidates.Count)$listed. " +
            'What to do: run UNINSTALL.cmd -Target Dedicated -GameRoot with the server folder you start, ' +
            'for the Steam dedicated server the folder that has StartServer64.bat. Nothing was changed.')
    }
    Assert-SMBRuntimeSafeExistingChain $candidates[0]
    return $candidates[0]
}

function Get-SMBRuntimeJarManifest {
    param([Parameter(Mandatory = $true)][string]$JarPath)
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($JarPath)
    try {
        $entry = $archive.GetEntry('META-INF/MANIFEST.MF')
        if ($null -eq $entry) {
            throw "JAR manifest is missing: $JarPath"
        }
        $reader = [IO.StreamReader]::new($entry.Open(), [Text.Encoding]::UTF8)
        try {
            $rawText = $reader.ReadToEnd()
        }
        finally {
            $reader.Dispose()
        }
        $text = [regex]::Replace($rawText, '\r?\n ', '')
        return [ordered]@{
            text = $text
            rawText = $rawText
            entries = @($archive.Entries | ForEach-Object FullName)
        }
    }
    finally {
        $archive.Dispose()
    }
}

function Read-SMBRuntimeCoreManifest {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][string]$Label,
        [Parameter(Mandatory = $true)][string[]]$RequiredFields,
        [Parameter(Mandatory = $true)][string]$Schema,
        [Parameter(Mandatory = $true)][AllowEmptyCollection()]
        [Collections.Generic.List[string]]$Errors
    )
    $bytes = [IO.File]::ReadAllBytes($PathValue)
    if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
        $Errors.Add($Label + '_size_invalid')
        return $null
    }
    $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
    $value = ConvertFrom-SMBRuntimeJson -Text $text
    $actualFields = @($value.PSObject.Properties.Name | Sort-Object)
    if (($actualFields -join '|') -ne (($RequiredFields | Sort-Object) -join '|')) {
        $Errors.Add($Label + '_fields_invalid')
    }
    if ([string]$value.schema -ne $Schema -or
            [string]$value.productId -ne $SMB_RUNTIME_PRODUCT_ID) {
        $Errors.Add($Label + '_identity_invalid')
    }
    return $value
}

function Test-SMBRuntimeSignatureFile {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][string]$Label,
        [Parameter(Mandatory = $true)][AllowEmptyCollection()]
        [Collections.Generic.List[string]]$Errors
    )
    $signatureText = [IO.File]::ReadAllText($PathValue).Trim()
    try {
        $signatureBytes = [Convert]::FromBase64String($signatureText)
        if ($signatureBytes.Length -ne 64) {
            $Errors.Add($Label + '_signature_length_invalid')
        }
    }
    catch {
        $Errors.Add($Label + '_signature_encoding_invalid')
    }
}

function Get-SMBRuntimeGameProfiles {
    param(
        [AllowNull()]$ManifestValue,
        [Parameter(Mandatory = $true)][AllowEmptyCollection()]
        [Collections.Generic.List[string]]$Errors
    )
    $profiles = [Collections.Generic.List[object]]::new()
    if ($null -eq $ManifestValue -or
            -not ($ManifestValue.PSObject.Properties.Name -contains 'gameProfiles')) {
        return @()
    }
    $entries = @($ManifestValue.gameProfiles)
    if ($entries.Count -lt 1 -or $entries.Count -gt $SMB_RUNTIME_GAME_PROFILE_LIMIT) {
        $Errors.Add('core_manifest_v2_game_profiles_invalid')
        return @()
    }
    $seen = [Collections.Generic.HashSet[string]]::new()
    foreach ($entry in $entries) {
        $fields = @($entry.PSObject.Properties.Name | Sort-Object)
        $gameBuild = [string]$entry.gameBuild
        $gameHash = ([string]$entry.gameJarSha256).ToUpperInvariant()
        if (($fields -join '|') -ne 'gameBuild|gameJarSha256' -or
                $gameBuild -notmatch '^[0-9]{1,4}\.[0-9]{1,4}(?:\.[0-9]{1,4})?$' -or
                $gameHash -notmatch '^[0-9A-F]{64}$' -or
                -not $seen.Add($gameHash)) {
            $Errors.Add('core_manifest_v2_game_profiles_invalid')
            return @()
        }
        $profiles.Add([ordered]@{
            gameBuild = $gameBuild
            gameJarSha256 = $gameHash
        })
    }
    return @($profiles)
}

function Get-SMBRuntimeGameSelection {
    param(
        [AllowNull()][string]$GameHash,
        [Parameter(Mandatory = $true)][System.Collections.IDictionary]$BundleValue
    )
    if ([string]::IsNullOrWhiteSpace($GameHash)) {
        return [ordered]@{ status = 'unavailable'; gameBuild = $null }
    }
    foreach ($gameProfile in @($BundleValue.gameProfiles)) {
        if ([string]$gameProfile.gameJarSha256 -eq $GameHash) {
            return [ordered]@{
                status = 'certified'
                gameBuild = [string]$gameProfile.gameBuild
            }
        }
    }
    if ([string]$BundleValue.uncertifiedGamePolicy -eq 'structural') {
        return [ordered]@{ status = 'structural'; gameBuild = $null }
    }
    return [ordered]@{ status = 'unsupported'; gameBuild = $null }
}

function Compare-SMBRuntimeVersion {
    param(
        [Parameter(Mandatory = $true)][string]$Left,
        [Parameter(Mandatory = $true)][string]$Right
    )
    $leftParts = @($Left.Split('.') | ForEach-Object { [int]$_ })
    $rightParts = @($Right.Split('.') | ForEach-Object { [int]$_ })
    for ($index = 0; $index -lt [Math]::Max($leftParts.Count, $rightParts.Count); $index++) {
        $leftValue = if ($index -lt $leftParts.Count) { $leftParts[$index] } else { 0 }
        $rightValue = if ($index -lt $rightParts.Count) { $rightParts[$index] } else { 0 }
        if ($leftValue -ne $rightValue) { return [Math]::Sign($leftValue - $rightValue) }
    }
    return 0
}

function Test-SMBRuntimeReleaseBundle {
    param(
        [Parameter(Mandatory = $true)][string]$RuntimeRootValue
    )
    $modInfo = Join-Path $RuntimeRootValue '42\mod.info'
    $bootstrap = Join-Path $RuntimeRootValue $SMB_RUNTIME_BOOTSTRAP_RELATIVE
    $bootstrapSidecar = Join-Path $RuntimeRootValue $SMB_RUNTIME_BOOTSTRAP_SIDECAR_RELATIVE
    $coreRoot = Join-Path $RuntimeRootValue $SMB_RUNTIME_CORE_RELATIVE
    $coreJar = Join-Path $coreRoot $SMB_RUNTIME_CORE_JAR_NAME
    $coreManifest = Join-Path $coreRoot $SMB_RUNTIME_CORE_MANIFEST_NAME
    $coreSignature = Join-Path $coreRoot $SMB_RUNTIME_CORE_SIGNATURE_NAME
    $coreManifestV2 = Join-Path $coreRoot $SMB_RUNTIME_CORE_MANIFEST_V2_NAME
    $coreSignatureV2 = Join-Path $coreRoot $SMB_RUNTIME_CORE_SIGNATURE_V2_NAME
    $errors = [Collections.Generic.List[string]]::new()
    $bootstrapHash = $null
    $coreHash = $null
    $manifestValue = $null
    $twinValue = $null
    $gameProfiles = @()
    $modInfoVersion = $null

    foreach ($required in @($modInfo, $bootstrap, $bootstrapSidecar, $coreJar,
            $coreManifest, $coreSignature, $coreManifestV2, $coreSignatureV2)) {
        if (-not (Test-Path -LiteralPath $required -PathType Leaf)) {
            $errors.Add("missing:$required")
        }
    }
    if ($errors.Count -eq 0) {
        try {
            $modInfoText = [IO.File]::ReadAllText($modInfo)
            $versionMatches = [regex]::Matches($modInfoText,
                '(?mi)^version=([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?)\s*$')
            if ($versionMatches.Count -ne 1) {
                $errors.Add('mod_info_version_invalid')
            }
            else {
                $modInfoVersion = $versionMatches[0].Groups[1].Value
            }
            Assert-SMBRuntimeSafeExistingChain $bootstrap
            Assert-SMBRuntimeSafeExistingChain $coreRoot
            $bootstrapHash = Get-SMBRuntimeSha256 $bootstrap
            if ($bootstrapHash -ne $SMB_RUNTIME_BOOTSTRAP_SHA256) {
                $errors.Add('bootstrap_pinned_hash_mismatch')
            }
            $sidecarText = [IO.File]::ReadAllText($bootstrapSidecar).Trim()
            $sidecarHash = (($sidecarText -split '\s+')[0]).ToUpperInvariant()
            if ($sidecarHash -notmatch '^[0-9A-F]{64}$' -or
                    $sidecarHash -ne $bootstrapHash) {
                $errors.Add('bootstrap_hash_mismatch')
            }
            $bootstrapJar = Get-SMBRuntimeJarManifest $bootstrap
            if ($bootstrapJar.text -notmatch '(?m)^Premain-Class: com\.simbaproduz\.smbruntime\.bootstrap\.SMBRuntimeBootstrapAgent\s*$' -or
                    $bootstrapJar.text -match '(?m)^(?:Main-Class|Class-Path):') {
                $errors.Add('bootstrap_manifest_invalid')
            }
            if (-not ($bootstrapJar.entries -contains
                    'com/simbaproduz/smbruntime/bootstrap/SMBRuntimeBootstrapAgent.class')) {
                $errors.Add('bootstrap_entrypoint_missing')
            }

            $twinValue = Read-SMBRuntimeCoreManifest -PathValue $coreManifest `
                -Label 'core_manifest' -Schema $SMB_RUNTIME_CORE_SCHEMA `
                -RequiredFields @('schema', 'productId', 'keyId', 'releaseSequence',
                    'coreVersion', 'runtimeProtocol', 'bootstrapMin', 'bootstrapMax',
                    'gameBuild', 'gameJarSha256', 'coreJarSha256', 'capabilities') `
                -Errors $errors
            $manifestValue = Read-SMBRuntimeCoreManifest -PathValue $coreManifestV2 `
                -Label 'core_manifest_v2' -Schema $SMB_RUNTIME_CORE_SCHEMA_V2 `
                -RequiredFields @('schema', 'productId', 'keyId', 'releaseSequence',
                    'coreVersion', 'runtimeProtocol', 'bootstrapMin', 'bootstrapMax',
                    'coreJarSha256', 'capabilities', 'gameProfiles',
                    'uncertifiedGamePolicy') `
                -Errors $errors
            $gameProfiles = @(Get-SMBRuntimeGameProfiles -ManifestValue $manifestValue `
                -Errors $errors)
            if ($null -ne $manifestValue -and
                    @('reject', 'structural') -cnotcontains
                        [string]$manifestValue.uncertifiedGamePolicy) {
                $errors.Add('core_manifest_v2_policy_invalid')
            }
            if ($null -ne $manifestValue) {
                $rangeValid = [string]$manifestValue.bootstrapMin -match '^[0-9]+(\.[0-9]+){1,2}$' -and
                    [string]$manifestValue.bootstrapMax -match '^[0-9]+(\.[0-9]+){1,2}$'
                if (-not $rangeValid -or
                        (Compare-SMBRuntimeVersion -Left ([string]$manifestValue.bootstrapMin) `
                            -Right $SMB_RUNTIME_BOOTSTRAP_VERSION) -gt 0 -or
                        (Compare-SMBRuntimeVersion -Left $SMB_RUNTIME_BOOTSTRAP_VERSION `
                            -Right ([string]$manifestValue.bootstrapMax)) -gt 0) {
                    $errors.Add('core_manifest_bootstrap_range_excludes_bootstrap')
                }
            }
            if ($null -ne $twinValue -and $null -ne $manifestValue) {
                $twinGameHash = ([string]$twinValue.gameJarSha256).ToUpperInvariant()
                $twinProfile = @($gameProfiles | Where-Object {
                    [string]$_.gameJarSha256 -eq $twinGameHash -and
                        [string]$_.gameBuild -ceq [string]$twinValue.gameBuild
                })
                if ($twinProfile.Count -ne 1 -or
                        [string]$twinValue.keyId -cne [string]$manifestValue.keyId -or
                        [long]$twinValue.releaseSequence -ne
                            [long]$manifestValue.releaseSequence -or
                        [string]$twinValue.coreVersion -cne
                            [string]$manifestValue.coreVersion -or
                        ([string]$twinValue.coreJarSha256).ToUpperInvariant() -ne
                            ([string]$manifestValue.coreJarSha256).ToUpperInvariant()) {
                    $errors.Add('core_manifest_twin_mismatch')
                }
            }
            if ($null -ne $manifestValue -and
                    -not [string]::IsNullOrWhiteSpace($modInfoVersion) -and
                    $modInfoVersion -cne [string]$manifestValue.coreVersion) {
                $errors.Add('mod_info_core_version_mismatch')
            }

            $coreHash = Get-SMBRuntimeSha256 $coreJar
            if ($null -ne $manifestValue -and
                    ([string]$manifestValue.coreJarSha256).ToUpperInvariant() -ne $coreHash) {
                $errors.Add('core_hash_mismatch')
            }
            $coreJarManifest = Get-SMBRuntimeJarManifest $coreJar
            if ($coreJarManifest.text -notmatch '(?m)^SMB-Runtime-Core: true\s*$' -or
                    $coreJarManifest.text -notmatch '(?m)^Implementation-Vendor-Id: com\.simbaproduz\s*$' -or
                    $coreJarManifest.text -match '(?m)^Class-Path:') {
                $errors.Add('core_jar_identity_invalid')
            }
            if (-not ($coreJarManifest.entries -contains
                    'com/simbaproduz/smbruntime/SMBRuntimeAgent.class')) {
                $errors.Add('core_entrypoint_missing')
            }

            Test-SMBRuntimeSignatureFile -PathValue $coreSignature `
                -Label 'core' -Errors $errors
            Test-SMBRuntimeSignatureFile -PathValue $coreSignatureV2 `
                -Label 'core_v2' -Errors $errors
        }
        catch {
            $errors.Add('bundle_validation_exception:' + $_.Exception.Message)
        }
    }
    return [ordered]@{
        valid = $errors.Count -eq 0
        errors = @($errors)
        modInfo = $modInfo
        packageVersion = $modInfoVersion
        bootstrap = $bootstrap
        bootstrapSidecar = $bootstrapSidecar
        bootstrapSha256 = $bootstrapHash
        coreRoot = $coreRoot
        coreJar = $coreJar
        coreJarSha256 = $coreHash
        coreManifest = $coreManifest
        coreSignature = $coreSignature
        coreManifestV2 = $coreManifestV2
        coreSignatureV2 = $coreSignatureV2
        gameProfiles = @($gameProfiles)
        uncertifiedGamePolicy = if ($null -ne $manifestValue) {
            [string]$manifestValue.uncertifiedGamePolicy
        } else { $null }
        releaseSequence = if ($null -ne $manifestValue) {
            [long]$manifestValue.releaseSequence
        } else { $null }
        coreVersion = if ($null -ne $manifestValue) {
            [string]$manifestValue.coreVersion
        } else { $null }
    }
}

function Test-SMBRuntimeOwnedAgentArgument {
    param(
        [Parameter(Mandatory = $true)][string]$Value,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths
    )
    if (-not $Value.StartsWith('-javaagent:',
            [StringComparison]::OrdinalIgnoreCase)) {
        return $false
    }
    $raw = $Value.Substring('-javaagent:'.Length)
    if ($raw.Length -ge 2 -and $raw.StartsWith('"') -and $raw.EndsWith('"')) {
        $raw = $raw.Substring(1, $raw.Length - 2)
    }
    if ([string]::IsNullOrWhiteSpace($raw) -or $raw -match '["\r\n]') {
        return $false
    }
    try {
        $candidate = Get-SMBRuntimeFullPath ($raw -replace '/', '\')
    }
    catch {
        return $false
    }
    foreach ($ownedPath in @($OwnedAgentPaths)) {
        try {
            $expected = Get-SMBRuntimeFullPath $ownedPath
            if ($candidate.Equals($expected,
                    [StringComparison]::OrdinalIgnoreCase)) {
                return $true
            }
        }
        catch {
            continue
        }
    }
    return $false
}

function Test-SMBRuntimeOwnedActivationArgument {
    param(
        [Parameter(Mandatory = $true)][string]$Value,
        [Parameter(Mandatory = $true)][string]$DesiredAgent,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths
    )
    if ($Value.Equals($DesiredAgent, [StringComparison]::OrdinalIgnoreCase)) {
        return $true
    }
    return Test-SMBRuntimeOwnedAgentArgument -Value $Value `
        -OwnedAgentPaths $OwnedAgentPaths
}

function Test-SMBRuntimeOwnedClasspathEntry {
    param(
        [Parameter(Mandatory = $true)][string]$Value,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths
    )
    if ([string]::IsNullOrWhiteSpace($Value) -or $Value -match '["\r\n]') {
        return $false
    }
    try {
        $candidate = Get-SMBRuntimeFullPath ($Value -replace '/', '\')
    }
    catch {
        return $false
    }
    foreach ($ownedPath in @($OwnedAgentPaths)) {
        try {
            $expected = Get-SMBRuntimeFullPath $ownedPath
            if ($candidate.Equals($expected,
                    [StringComparison]::OrdinalIgnoreCase)) {
                return $true
            }
        }
        catch {
            continue
        }
    }
    return $false
}

function Test-SMBRuntimeManagedPropertyArgument {
    param([Parameter(Mandatory = $true)][string]$Value)
    return $Value.StartsWith('-Dsmb.runtime.gameJar=',
            [StringComparison]::OrdinalIgnoreCase) -or
        $Value.StartsWith('-Dsmb.runtime.mode=',
            [StringComparison]::OrdinalIgnoreCase)
}

function Test-SMBRuntimeOwnedServerBridgeArgument {
    param(
        [Parameter(Mandatory = $true)][string]$Value,
        [string]$BridgeJarPath = ''
    )
    if ([string]::IsNullOrWhiteSpace($BridgeJarPath) -or
            -not $Value.StartsWith('-javaagent:', [StringComparison]::OrdinalIgnoreCase)) {
        return $false
    }
    $raw = $Value.Substring('-javaagent:'.Length)
    if ($raw.Length -ge 2 -and $raw.StartsWith('"') -and $raw.EndsWith('"')) {
        $raw = $raw.Substring(1, $raw.Length - 2)
    }
    if ([string]::IsNullOrWhiteSpace($raw) -or $raw -match '["\r\n]') {
        return $false
    }
    try {
        $candidate = Get-SMBRuntimeFullPath ($raw -replace '/', '\')
        $alternateJars = $ExecutionContext.SessionState.PSVariable.GetValue(
            'SMBRuntimeAlternateServerBridgeJarPaths')
        foreach ($ownedJar in @(@($BridgeJarPath) + @($alternateJars | Where-Object { $_ }))) {
            if ($candidate.Equals((Get-SMBRuntimeFullPath $ownedJar),
                    [StringComparison]::OrdinalIgnoreCase)) {
                return $true
            }
        }
        return $false
    }
    catch {
        return $false
    }
}

function Test-SMBRuntimeWmiTimeoutArgument {
    param([Parameter(Mandatory = $true)][string]$Value)
    return $Value.StartsWith('-Doshi.util.wmi.timeout=',
        [StringComparison]::OrdinalIgnoreCase)
}

function Test-SMBRuntimeOwnedBridgeArgument {
    param(
        [Parameter(Mandatory = $true)][string]$Value,
        [string]$BridgeDllPath = ''
    )
    if ([string]::IsNullOrWhiteSpace($BridgeDllPath) -or
            -not $Value.StartsWith('-agentpath:',
                [StringComparison]::OrdinalIgnoreCase)) {
        return $false
    }
    $raw = $Value.Substring('-agentpath:'.Length)
    if ($raw.Length -ge 2 -and $raw.StartsWith('"') -and $raw.EndsWith('"')) {
        $raw = $raw.Substring(1, $raw.Length - 2)
    }
    if ([string]::IsNullOrWhiteSpace($raw) -or $raw -match '["\r\n]') {
        return $false
    }
    try {
        $candidate = Get-SMBRuntimeFullPath ($raw -replace '/', '\')
        $alternateDlls = $ExecutionContext.SessionState.PSVariable.GetValue(
            'SMBRuntimeAlternateBridgeDllPaths')
        $expected = @(@(@($BridgeDllPath) + @($alternateDlls | Where-Object { $_ })) |
            ForEach-Object { Get-SMBRuntimeFullPath $_ })
    }
    catch {
        return $false
    }
    return @($expected | Where-Object {
        $candidate.Equals([string]$_, [StringComparison]::OrdinalIgnoreCase)
    }).Count -gt 0
}

function Get-SMBRuntimeWindowsCodePage {
    try {
        return [int](Get-ItemProperty -LiteralPath `
            'HKLM:\SYSTEM\CurrentControlSet\Control\Nls\CodePage' -Name 'ACP' `
            -ErrorAction Stop).ACP
    }
    catch {
        return [Globalization.CultureInfo]::CurrentCulture.TextInfo.ANSICodePage
    }
}

function Test-SMBRuntimeLauncherReadablePath {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][int]$CodePage
    )
    if ($CodePage -eq 65001) {
        return $true
    }
    foreach ($character in $PathValue.ToCharArray()) {
        if ([int]$character -gt 127) {
            return $false
        }
    }
    return $true
}

function Get-SMBRuntimeAsciiBootstrapContainer {
    param([Parameter(Mandatory = $true)][string]$StateRootValue)
    $programData = [Environment]::GetFolderPath('CommonApplicationData')
    if ([string]::IsNullOrWhiteSpace($programData)) {
        return ''
    }
    $bytes = [Text.UTF8Encoding]::new($false).GetBytes(
        (Get-SMBRuntimeFullPath $StateRootValue).ToLowerInvariant())
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $digest = $sha.ComputeHash($bytes)
    }
    finally {
        $sha.Dispose()
    }
    $suffix = ([BitConverter]::ToString($digest, 0, 8) -replace '-', '').ToLowerInvariant()
    return Get-SMBRuntimeFullPath (Join-Path $programData ($SMB_RUNTIME_ASCII_BOOTSTRAP_PREFIX + $suffix))
}

function Get-SMBRuntimeStableRootCandidates {
    param([Parameter(Mandatory = $true)][string]$StateRootValue)
    $candidates = @(Get-SMBRuntimeFullPath (Join-Path $StateRootValue 'bootstrap'))
    $container = Get-SMBRuntimeAsciiBootstrapContainer -StateRootValue $StateRootValue
    if (-not [string]::IsNullOrWhiteSpace($container)) {
        $candidates += Get-SMBRuntimeFullPath (Join-Path $container 'bootstrap')
    }
    return $candidates
}

function Assert-SMBRuntimeAsciiBootstrapContainer {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    if (-not (Test-Path -LiteralPath $PathValue)) {
        return
    }
    Assert-SMBRuntimeSafeExistingChain $PathValue
    if (-not (Test-Path -LiteralPath $PathValue -PathType Container)) {
        throw ('A file blocks the SMB Runtime startup folder: ' + $PathValue + '. Nothing was changed.')
    }
    $info = [IO.DirectoryInfo]::new($PathValue)
    $sections = [Security.AccessControl.AccessControlSections]::Owner
    $getter = [IO.DirectoryInfo].GetMethod('GetAccessControl',
        [Type[]]@([Security.AccessControl.AccessControlSections]))
    $security = if ($null -ne $getter) {
        $getter.Invoke($info, @($sections))
    }
    else {
        [IO.FileSystemAclExtensions]::GetAccessControl($info, $sections)
    }
    $owner = $security.GetOwner([Security.Principal.SecurityIdentifier]).Value
    $current = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    if (@($current, 'S-1-5-18', 'S-1-5-32-544') -notcontains $owner) {
        throw ('The SMB Runtime startup folder ' + $PathValue + ' belongs to another Windows ' +
            'account (' + $owner + '), so it cannot be trusted. Nothing was changed.')
    }
}

function New-SMBRuntimeAsciiBootstrapContainer {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)]
        [AllowEmptyCollection()]
        [Collections.Generic.List[string]]$CreatedDirectories
    )
    Assert-SMBRuntimeAsciiBootstrapContainer $PathValue
    if (Test-Path -LiteralPath $PathValue -PathType Container) {
        return
    }
    $parent = Split-Path -Parent $PathValue
    if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
        throw ('The Windows ProgramData folder is missing: ' + $parent + '. Nothing was changed.')
    }
    Assert-SMBRuntimeSafeExistingChain $parent
    $inherit = [Security.AccessControl.InheritanceFlags]'ContainerInherit, ObjectInherit'
    $propagation = [Security.AccessControl.PropagationFlags]::None
    $allow = [Security.AccessControl.AccessControlType]::Allow
    $security = [Security.AccessControl.DirectorySecurity]::new()
    $security.SetAccessRuleProtection($true, $false)
    foreach ($sid in @([Security.Principal.WindowsIdentity]::GetCurrent().User,
            [Security.Principal.SecurityIdentifier]::new('S-1-5-18'),
            [Security.Principal.SecurityIdentifier]::new('S-1-5-32-544'))) {
        $security.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($sid,
            [Security.AccessControl.FileSystemRights]::FullControl, $inherit, $propagation, $allow))
    }
    $security.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        [Security.Principal.SecurityIdentifier]::new('S-1-5-32-545'),
        [Security.AccessControl.FileSystemRights]::ReadAndExecute, $inherit, $propagation, $allow))
    $withSecurity = [IO.Directory].GetMethod('CreateDirectory',
        [Type[]]@([string], [Security.AccessControl.DirectorySecurity]))
    if ($null -ne $withSecurity) {
        $null = $withSecurity.Invoke($null, @($PathValue, $security))
    }
    else {
        $info = [IO.Directory]::CreateDirectory($PathValue)
        [IO.FileSystemAclExtensions]::SetAccessControl($info, $security)
    }
    $CreatedDirectories.Add((Get-SMBRuntimeFullPath $PathValue))
    Assert-SMBRuntimeAsciiBootstrapContainer $PathValue
}

function Test-SMBRuntimeZombieBuddyArgument {
    param([Parameter(Mandatory = $true)][string]$Value)
    return $Value -match '(?i)^-agentlib:zbNative(=|$)' -or
        $Value -match '(?i)^-agentpath:.*zbNative[^\\/]*\.dll' -or
        $Value -match '(?i)^-javaagent:.*ZombieBuddy[^\\/]*\.jar'
}

function Get-SMBRuntimeBytesSha256 {
    param([Parameter(Mandatory = $true)][byte[]]$Bytes)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($Bytes)) -replace '-', '')
    }
    finally {
        $sha.Dispose()
    }
}

function Test-SMBRuntimeInstrumentBridgeSource {
    param([string]$RuntimeRootValue = '')
    $errors = [Collections.Generic.List[string]]::new()
    $dllPath = $null
    $jarPath = $null
    if ([string]::IsNullOrWhiteSpace($RuntimeRootValue)) {
        $errors.Add('instrument_runtime_root_unavailable')
    }
    else {
        $dllPath = Join-Path $RuntimeRootValue (
            $SMB_RUNTIME_INSTRUMENT_RELATIVE + '\' + $SMB_RUNTIME_INSTRUMENT_DLL_NAME)
        $jarPath = Join-Path $RuntimeRootValue (
            $SMB_RUNTIME_INSTRUMENT_RELATIVE + '\' + $SMB_RUNTIME_INSTRUMENT_JAR_NAME)
        foreach ($item in @(
                @{ label = 'dll'; path = $dllPath; hash = $SMB_RUNTIME_INSTRUMENT_DLL_SHA256 },
                @{ label = 'jar'; path = $jarPath; hash = $SMB_RUNTIME_INSTRUMENT_JAR_SHA256 })) {
            try {
                if (-not (Test-Path -LiteralPath $item.path -PathType Leaf)) {
                    $errors.Add('instrument_' + $item.label + '_missing')
                    continue
                }
                Assert-SMBRuntimeSafeExistingChain $item.path
                if ((Get-SMBRuntimeSha256 $item.path) -ne $item.hash) {
                    $errors.Add('instrument_' + $item.label + '_hash_mismatch')
                }
            }
            catch {
                $errors.Add('instrument_' + $item.label + '_unreadable:' +
                    $_.Exception.Message)
            }
        }
    }
    return [ordered]@{
        valid = $errors.Count -eq 0
        errors = @($errors)
        dll = $dllPath
        jar = $jarPath
    }
}

function Get-SMBRuntimeVdfLaunchOptions {
    param(
        [Parameter(Mandatory = $true)][string]$Text,
        [Parameter(Mandatory = $true)][string]$AppId
    )
    $values = [Collections.Generic.List[string]]::new()
    $tokens = [regex]::Matches($Text, '"((?:\\.|[^"\\])*)"|[{}]')
    $stack = [Collections.Generic.List[string]]::new()
    $index = 0
    while ($index -lt $tokens.Count) {
        $token = $tokens[$index]
        if ($token.Value -eq '}') {
            if ($stack.Count -gt 0) { $stack.RemoveAt($stack.Count - 1) }
            $index++
            continue
        }
        if ($token.Value -eq '{') {
            $index++
            continue
        }
        $key = [regex]::Replace($token.Groups[1].Value, '\\(.)', '$1')
        $next = if ($index + 1 -lt $tokens.Count) { $tokens[$index + 1] } else { $null }
        if ($null -eq $next) { break }
        if ($next.Value -eq '{') {
            $stack.Add($key)
            $index += 2
            continue
        }
        if ($next.Value -ne '}' -and
                $key.Equals('LaunchOptions', [StringComparison]::OrdinalIgnoreCase) -and
                $stack.Count -gt 0 -and $stack[$stack.Count - 1] -eq $AppId) {
            $values.Add([regex]::Replace($next.Groups[1].Value, '\\(.)', '$1'))
        }
        $index += 2
    }
    return @($values)
}

function Get-SMBRuntimeSteamLaunchOptionsScan {
    param([string[]]$ExplicitRoots = @())
    $scan = [ordered]@{
        zombieBuddy = $false
        files = @()
        errors = @()
        launchOptions = @()
    }
    $options = [Collections.Generic.List[string]]::new()
    $files = [Collections.Generic.List[string]]::new()
    $errors = [Collections.Generic.List[string]]::new()
    try {
        $roots = @(Get-SMBRuntimeSteamRoots -ExplicitRoots $ExplicitRoots)
        foreach ($root in $roots) {
            $userdata = Join-Path $root 'userdata'
            if (-not (Test-Path -LiteralPath $userdata -PathType Container)) {
                continue
            }
            foreach ($user in @(Get-ChildItem -LiteralPath $userdata -Directory `
                    -ErrorAction SilentlyContinue)) {
                $config = Join-Path $user.FullName 'config\localconfig.vdf'
                if (-not (Test-Path -LiteralPath $config -PathType Leaf)) {
                    continue
                }
                try {
                    $text = [IO.File]::ReadAllText($config)
                    foreach ($option in @(Get-SMBRuntimeVdfLaunchOptions -Text $text `
                            -AppId $SMB_RUNTIME_GAME_APP_ID)) {
                        $options.Add([string]$option)
                        if ($option -match '(?i)zbNative') {
                            if (-not $files.Contains($config)) { $files.Add($config) }
                        }
                    }
                }
                catch {
                    $errors.Add($config + ': ' + $_.Exception.Message)
                }
            }
        }
    }
    catch {
        $errors.Add($_.Exception.Message)
    }
    $scan.zombieBuddy = $files.Count -gt 0
    $scan.files = @($files)
    $scan.errors = @($errors)
    $scan.launchOptions = @($options)
    return $scan
}

function Get-SMBRuntimeReceiptBridgeClaim {
    param([Parameter(Mandatory = $true)][string]$ReceiptPathValue)
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        return $false
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $false
        }
        $value = ConvertFrom-SMBRuntimeJson -Text (
            [Text.UTF8Encoding]::new($false, $true).GetString($bytes))
        return ($value.PSObject.Properties.Name -contains 'instrumentBridge') -and
            [bool]$value.instrumentBridge
    }
    catch {
        return $false
    }
}

function Get-SMBRuntimeReceiptMods3DClaim {
    param([Parameter(Mandatory = $true)][string]$ReceiptPathValue)
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        return $false
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $false
        }
        $value = ConvertFrom-SMBRuntimeJson -Text (
            [Text.UTF8Encoding]::new($false, $true).GetString($bytes))
        $names = @($value.PSObject.Properties.Name)
        if ($names -contains 'mods3D') {
            return [bool]$value.mods3D
        }
        return ($names -contains 'instrumentBridge') -and [bool]$value.instrumentBridge
    }
    catch {
        return $false
    }
}

function Remove-SMBRuntimeBridgeFiles {
    param(
        [string[]]$Files = @(),
        [string]$Folder = '',
        [string]$StableRootValue = ''
    )
    foreach ($file in @($Files)) {
        if (-not [string]::IsNullOrWhiteSpace($file) -and
                (Test-Path -LiteralPath $file -PathType Leaf)) {
            Remove-Item -LiteralPath $file -Force
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($Folder) -and
            -not [string]::IsNullOrWhiteSpace($StableRootValue) -and
            -not (Get-SMBRuntimeFullPath $Folder).Equals(
                (Get-SMBRuntimeFullPath $StableRootValue), [StringComparison]::OrdinalIgnoreCase) -and
            (Test-Path -LiteralPath $Folder -PathType Container) -and
            @(Get-ChildItem -LiteralPath $Folder -Force).Count -eq 0) {
        Remove-Item -LiteralPath $Folder -Force
    }
}

function Test-SMBRuntimeReceiptBridgeMatches {
    param(
        [AllowNull()][object]$ReceiptValue,
        [Parameter(Mandatory = $true)][bool]$Desired,
        [string]$TargetValue = 'Client',
        [bool]$Mods3DDesired = $false
    )
    if ($null -eq $ReceiptValue) {
        return $false
    }
    $on = ($ReceiptValue.PSObject.Properties.Name -contains 'instrumentBridge') -and
        [bool]$ReceiptValue.instrumentBridge
    if ($on -ne $Desired) {
        return $false
    }
    if ($on -and $TargetValue -ne 'Dedicated') {
        $receiptMods3D = if ($ReceiptValue.PSObject.Properties.Name -contains 'mods3D') {
            [bool]$ReceiptValue.mods3D
        } else { $true }
        if ($receiptMods3D -ne $Mods3DDesired) {
            return $false
        }
    }
    if ($on -and $TargetValue -eq 'Dedicated') {
        return ([string]$ReceiptValue.instrumentJarSha256).ToUpperInvariant() -ceq
            $SMB_RUNTIME_INSTRUMENT_JAR_SHA256
    }
    if ($on) {
        return ([string]$ReceiptValue.instrumentDllSha256).ToUpperInvariant() -ceq
                $SMB_RUNTIME_INSTRUMENT_DLL_SHA256 -and
            ([string]$ReceiptValue.instrumentJarSha256).ToUpperInvariant() -ceq
                $SMB_RUNTIME_INSTRUMENT_JAR_SHA256
    }
    return $true
}

function Get-SMBRuntimeInstrumentBridgeStatus {
    param(
        [Parameter(Mandatory = $true)][object]$LauncherStateValue,
        [Parameter(Mandatory = $true)][bool]$Desired,
        [AllowEmptyString()][Parameter(Mandatory = $true)][string]$DllPath,
        [Parameter(Mandatory = $true)][string]$JarPath,
        [bool]$Mods3D = $false
    )
    $dllApplies = -not [string]::IsNullOrWhiteSpace($DllPath)
    $dllPresent = $dllApplies -and (Test-Path -LiteralPath $DllPath -PathType Leaf)
    $jarPresent = Test-Path -LiteralPath $JarPath -PathType Leaf
    $dllOk = (-not $dllApplies) -or ($dllPresent -and
        (Get-SMBRuntimeSha256 $DllPath) -ceq $SMB_RUNTIME_INSTRUMENT_DLL_SHA256)
    $jarOk = $jarPresent -and
        (Get-SMBRuntimeSha256 $JarPath) -ceq $SMB_RUNTIME_INSTRUMENT_JAR_SHA256
    $entries = @($LauncherStateValue.bridgeAgents)
    $expectedEntry = if ($dllApplies) { '-agentpath:' + $DllPath } else { '-javaagent:"' + $JarPath + '"' }
    $entryExact = if ($Desired) {
        $entries.Count -eq 1 -and $entries[0] -ceq $expectedEntry
    } else {
        $entries.Count -eq 0
    }
    $filesExact = if ($Desired) { $dllOk -and $jarOk } else {
        -not $dllPresent -and -not $jarPresent
    }
    return [ordered]@{
        desired = $Desired
        filesPresent = ((-not $dllApplies) -or $dllPresent) -and $jarPresent
        dllSha256Ok = $dllOk
        jarSha256Ok = $jarOk
        launcherEntryPresent = $entries.Count -gt 0
        launcherEntryExact = $entryExact
        wmiTimeoutPresent = @($LauncherStateValue.wmiTimeoutArguments).Count -gt 0
        wmiTimeoutExact = (-not $Mods3D) -or
            @($LauncherStateValue.wmiTimeoutArguments).Count -ge 1
        mods3D = $Mods3D
        filesExact = $filesExact
        zombieBuddyPresent = [bool]$LauncherStateValue.zombieBuddy
    }
}

function Get-SMBRuntimeLauncherState {
    param(
        [Parameter(Mandatory = $true)][string]$Text,
        [Parameter(Mandatory = $true)][string]$Format,
        [Parameter(Mandatory = $true)][string]$DesiredAgent,
        [Parameter(Mandatory = $true)][string]$DesiredMode,
        [Parameter(Mandatory = $true)][string]$DesiredGame,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths,
        [string]$BridgeDllPath = '',
        [bool]$BridgeDesired = $false,
        [string]$BridgeJarPath = '',
        [bool]$Mods3DDesired = $false
    )
    if ($Format -eq 'json') {
        $configuration = ConvertFrom-SMBRuntimeJson -Text $Text
        if ($null -eq $configuration.vmArgs) {
            throw 'ProjectZomboid64.json has no vmArgs array.'
        }
        if ($null -eq $configuration.classpath) {
            throw 'ProjectZomboid64.json has no classpath array.'
        }
        $arguments = @($configuration.vmArgs | ForEach-Object { [string]$_ })
        $classpath = @($configuration.classpath | ForEach-Object { [string]$_ })
        $ownedAgents = @($arguments | Where-Object {
            Test-SMBRuntimeOwnedActivationArgument -Value $_ `
                -DesiredAgent $DesiredAgent -OwnedAgentPaths $OwnedAgentPaths
        })
        $allAgents = @($arguments | Where-Object {
            $_.StartsWith('-javaagent:', [StringComparison]::OrdinalIgnoreCase) -or
                $_.StartsWith('-Djava.system.class.loader=',
                    [StringComparison]::OrdinalIgnoreCase)
        })
        $ownedClasspathEntries = @($classpath | Where-Object {
            Test-SMBRuntimeOwnedClasspathEntry -Value $_ `
                -OwnedAgentPaths $OwnedAgentPaths
        })
        $runtimeProperties = @($arguments | Where-Object {
            Test-SMBRuntimeManagedPropertyArgument $_
        })
        $bridgeAgents = @($arguments | Where-Object {
            Test-SMBRuntimeOwnedBridgeArgument -Value $_ -BridgeDllPath $BridgeDllPath
        })
        $otherNativeAgents = @($arguments | Where-Object {
            ($_.StartsWith('-agentpath:', [StringComparison]::OrdinalIgnoreCase) -or
                $_.StartsWith('-agentlib:', [StringComparison]::OrdinalIgnoreCase)) -and
            -not (Test-SMBRuntimeOwnedBridgeArgument -Value $_ `
                -BridgeDllPath $BridgeDllPath)
        })
        $zombieBuddy = @($arguments | Where-Object {
            Test-SMBRuntimeZombieBuddyArgument $_
        }).Count -gt 0
        $wmiTimeout = @($arguments | Where-Object {
            Test-SMBRuntimeWmiTimeoutArgument $_
        })
        $installedExactCore = $ownedAgents.Count -eq 1 -and
            $ownedAgents[0] -ceq $DesiredAgent -and
            $ownedClasspathEntries.Count -eq 1 -and
            $ownedClasspathEntries[0] -ceq $OwnedAgentPaths[0] -and
            $runtimeProperties.Count -eq 2 -and
            $runtimeProperties -ccontains $DesiredMode -and
            $runtimeProperties -ccontains $DesiredGame
        $bridgeExact = if ($BridgeDesired) {
            $bridgeAgents.Count -eq 1 -and
                $bridgeAgents[0] -ceq ('-agentpath:' + $BridgeDllPath) -and
                ((-not $Mods3DDesired) -or $wmiTimeout.Count -ge 1)
        } else {
            $bridgeAgents.Count -eq 0
        }
        return [ordered]@{
            configuration = $configuration
            arguments = $arguments
            classpath = $classpath
            serverLine = $null
            ownedAgents = $ownedAgents
            ownedClasspathEntries = $ownedClasspathEntries
            otherAgents = @($allAgents | Where-Object {
                -not (Test-SMBRuntimeOwnedActivationArgument -Value $_ `
                    -DesiredAgent $DesiredAgent -OwnedAgentPaths $OwnedAgentPaths)
            })
            otherNativeAgents = $otherNativeAgents
            bridgeAgents = $bridgeAgents
            wmiTimeoutArguments = $wmiTimeout
            zombieBuddy = $zombieBuddy
            runtimeProperties = $runtimeProperties
            installedExactCore = $installedExactCore
            installedExact = $installedExactCore -and $bridgeExact
        }
    }

    $serverPattern = '(?mi)^[^\r\n]*?[\\/]java\.exe"[^\r\n]*\bzombie\.network\.GameServer\b[^\r\n]*(?=\r?$)'
    $matches = @([regex]::Matches($Text, $serverPattern))
    if ($matches.Count -ne 1) {
        throw "Dedicated launcher must contain exactly one supported GameServer Java command; found=$($matches.Count)"
    }
    $line = $matches[0].Value
    $agentPattern = '(?i)(?<!\S)-javaagent:(?:"[^"\r\n]+"|[^\s\r\n]+)'
    $propertyPattern = '(?i)(?<!\S)-Dsmb\.runtime\.(?:gameJar|mode)=(?:"[^"\r\n]*"|[^\s\r\n]+)'
    $allAgents = @([regex]::Matches($line, $agentPattern) | ForEach-Object Value)
    $ownedAgents = @($allAgents | Where-Object {
        Test-SMBRuntimeOwnedAgentArgument -Value $_ -OwnedAgentPaths $OwnedAgentPaths
    })
    $serverBridgeAgents = @($allAgents | Where-Object {
        Test-SMBRuntimeOwnedServerBridgeArgument -Value $_ -BridgeJarPath $BridgeJarPath
    })
    $runtimeProperties = @([regex]::Matches($line, $propertyPattern) |
        ForEach-Object Value)
    $installedExactCore = $ownedAgents.Count -eq 1 -and
        $ownedAgents[0] -ceq $DesiredAgent -and
        $runtimeProperties.Count -eq 2 -and
        $runtimeProperties -ccontains $DesiredMode -and
        $runtimeProperties -ccontains $DesiredGame
    $serverBridgeExact = if ($BridgeDesired -and -not [string]::IsNullOrWhiteSpace($BridgeJarPath)) {
        $serverBridgeAgents.Count -eq 1 -and $ownedAgents.Count -eq 1 -and
            $serverBridgeAgents[0] -ceq ('-javaagent:"' + $BridgeJarPath + '"') -and
            $line.IndexOf($ownedAgents[0], [StringComparison]::Ordinal) -lt
                $line.IndexOf($serverBridgeAgents[0], [StringComparison]::Ordinal)
    } else {
        $serverBridgeAgents.Count -eq 0
    }
    return [ordered]@{
        configuration = $null
        arguments = @($allAgents + $runtimeProperties)
        classpath = @()
        serverLine = $line
        ownedAgents = $ownedAgents
        ownedClasspathEntries = @()
        otherAgents = @($allAgents | Where-Object {
            -not (Test-SMBRuntimeOwnedAgentArgument -Value $_ `
                -OwnedAgentPaths $OwnedAgentPaths) -and
            -not (Test-SMBRuntimeOwnedServerBridgeArgument -Value $_ -BridgeJarPath $BridgeJarPath)
        })
        otherNativeAgents = @()
        bridgeAgents = $serverBridgeAgents
        wmiTimeoutArguments = @()
        zombieBuddy = @($allAgents | Where-Object {
            Test-SMBRuntimeZombieBuddyArgument $_
        }).Count -gt 0
        runtimeProperties = $runtimeProperties
        installedExactCore = $installedExactCore
        installedExact = $installedExactCore -and $serverBridgeExact
    }
}

function Get-SMBRuntimeCertifiedCompanionArgument {
    param([object]$State, [string]$GameJar, [string]$GameHash, [object]$SteamLaunchScan)

    if (@($State.otherNativeAgents).Count -ne 0) {
        return ''
    }
    $foreign = @($State.otherAgents | Where-Object { $_.StartsWith('-javaagent:') })
    if ($foreign.Count -ne 1) {
        return ''
    }
    $options = @($State.arguments)
    $alreadyOrdered = @($State.bridgeAgents).Count -eq 1 -and
        [Array]::IndexOf($options, $foreign[0]) -lt [Array]::IndexOf($options, $State.bridgeAgents[0])
    $entry = $foreign[0].Substring('-javaagent:'.Length)
    if ($entry.Contains('=') -or [string]::IsNullOrWhiteSpace($entry)) {
        return ''
    }
    try {
        $gameFolder = Split-Path -Parent $GameJar
        $expected = Join-Path $gameFolder 'pzopt\agent\pzopt-agent.jar'
        $agent = if ([IO.Path]::IsPathRooted($entry)) { [IO.Path]::GetFullPath($entry) } else {
            [IO.Path]::GetFullPath((Join-Path $gameFolder $entry))
        }
        if ($agent -ine $expected -or -not (Test-Path -LiteralPath $agent -PathType Leaf)) {
            return ''
        }
        Assert-SMBRuntimeSafeExistingChain $agent
        $overrides = Join-Path $gameFolder 'pzopt\overrides'
        if (-not (Test-Path -LiteralPath $overrides -PathType Container)) {
            return ''
        }
        Assert-SMBRuntimeSafeExistingChain $overrides
        if ($alreadyOrdered) {
            return $foreign[0]
        }

        $launchOptions = @($SteamLaunchScan.launchOptions)
        if (@($SteamLaunchScan.errors).Count -ne 0 -or $launchOptions.Count -eq 0) {
            return ''
        }
        $wrapper = Join-Path $gameFolder 'pzopt-launch.cmd'
        if (-not (Test-Path -LiteralPath $wrapper -PathType Leaf)) {
            return ''
        }
        Assert-SMBRuntimeSafeExistingChain $wrapper
        $console = Join-Path $env:SystemRoot 'System32\conhost.exe'
        $expectedLaunchOption = '"{0}" --headless "{1}" %command%' -f $console, $wrapper
        foreach ($option in $launchOptions) {
            $trimmed = $option.Trim()
            if ($trimmed -ine $expectedLaunchOption -and
                    -not $trimmed.StartsWith($expectedLaunchOption + ' ',
                        [StringComparison]::OrdinalIgnoreCase)) {
                return ''
            }
        }
        return $foreign[0]
    }
    catch {
        return ''
    }
}

function Get-SMBRuntimeLauncherText {
    param(
        [Parameter(Mandatory = $true)][object]$State,
        [Parameter(Mandatory = $true)][string]$OriginalText,
        [Parameter(Mandatory = $true)][string]$Format,
        [Parameter(Mandatory = $true)][bool]$InstallEnabled,
        [Parameter(Mandatory = $true)][string]$DesiredAgent,
        [Parameter(Mandatory = $true)][string]$DesiredMode,
        [Parameter(Mandatory = $true)][string]$DesiredGame,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths,
        [string]$BridgeDllPath = '',
        [bool]$BridgeDesired = $false,
        [bool]$DropBridgeWmi = $false,
        [string]$BridgeJarPath = '',
        [bool]$Mods3DDesired = $false,
        [bool]$RewriteLibraryPath = $true,
        [string]$KeepCompanionAhead = ''
    )
    if ($Format -eq 'json') {
        $kept = @($State.arguments | Where-Object {
            -not (Test-SMBRuntimeOwnedActivationArgument -Value $_ `
                -DesiredAgent $DesiredAgent -OwnedAgentPaths $OwnedAgentPaths) -and
            -not (Test-SMBRuntimeManagedPropertyArgument $_) -and
            -not (Test-SMBRuntimeOwnedBridgeArgument -Value $_ `
                -BridgeDllPath $BridgeDllPath) -and
            -not ($DropBridgeWmi -and $_ -ieq $SMB_RUNTIME_WMI_TIMEOUT_ARGUMENT)
        })
        $keptClasspath = @($State.classpath | Where-Object {
            -not (Test-SMBRuntimeOwnedClasspathEntry -Value $_ `
                -OwnedAgentPaths $OwnedAgentPaths)
        })
        if ($InstallEnabled) {
            $ownedHead = @($DesiredAgent, $DesiredMode, $DesiredGame)
            if ($BridgeDesired) {
                $ownedHead += ('-agentpath:' + $BridgeDllPath)
            }
            if ($Mods3DDesired -and
                    @($kept | Where-Object { Test-SMBRuntimeWmiTimeoutArgument $_ }).Count -eq 0) {
                $ownedHead += $SMB_RUNTIME_WMI_TIMEOUT_ARGUMENT
            }
            $companionIndex = if ($KeepCompanionAhead) {
                [Array]::IndexOf($kept, $KeepCompanionAhead)
            } else { -1 }
            if ($companionIndex -ge 0) {
                $prefix = @($kept | Select-Object -First ($companionIndex + 1))
                $suffix = @($kept | Select-Object -Skip ($companionIndex + 1))
                $State.configuration.vmArgs = $prefix + $ownedHead + $suffix
            }
            else {
                $State.configuration.vmArgs = $ownedHead + $kept
            }
            $State.configuration.classpath = @($OwnedAgentPaths[0]) +
                $keptClasspath
        }
        else {
            $State.configuration.vmArgs = $kept
            $State.configuration.classpath = $keptClasspath
        }
        return ($State.configuration | ConvertTo-Json -Depth 32) +
            [Environment]::NewLine
    }

    $line = [string]$State.serverLine
    $agentPattern = '(?i)(?<!\S)-javaagent:(?:"[^"\r\n]+"|[^\s\r\n]+)'
    $propertyPattern = '(?i)(?<!\S)-Dsmb\.runtime\.(?:gameJar|mode)=(?:"[^"\r\n]*"|[^\s\r\n]+)'
    $clean = [regex]::Replace($line, $agentPattern, {
        param($match)
        if (Test-SMBRuntimeOwnedAgentArgument -Value $match.Value `
                -OwnedAgentPaths $OwnedAgentPaths) { return '' }
        if (Test-SMBRuntimeOwnedServerBridgeArgument -Value $match.Value `
                -BridgeJarPath $BridgeJarPath) { return '' }
        return $match.Value
    })
    $clean = [regex]::Replace($clean, $propertyPattern, '')
    if ($InstallEnabled -and $RewriteLibraryPath) {
        $clean = [regex]::Replace($clean,
            '(?i)-Djava\.library\.path=[^\s\r\n]+',
            '-Djava.library.path=' + (Join-Path $gameRootFull 'win64') + ';.')
    }
    $clean = $clean.TrimEnd()
    if ($InstallEnabled) {
        $prefix = [regex]::Match($clean,
            '^(?<java>.*?[\\/]java\.exe")(?<rest>\s+.*)$',
            [Text.RegularExpressions.RegexOptions]::IgnoreCase)
        if (-not $prefix.Success) {
            throw 'Dedicated GameServer Java command has an unsupported shape.'
        }
        $serverBridge = if ($BridgeDesired -and -not [string]::IsNullOrWhiteSpace($BridgeJarPath)) {
            ' -javaagent:"' + $BridgeJarPath + '"'
        } else { '' }
        $newLine = $prefix.Groups['java'].Value + ' ' + $DesiredAgent + $serverBridge + ' ' +
            $DesiredMode + ' ' + $DesiredGame + ' ' + $prefix.Groups['rest'].Value.TrimStart()
    }
    else {
        $newLine = $clean
    }
    $index = $OriginalText.IndexOf($line, [StringComparison]::Ordinal)
    if ($index -lt 0) {
        throw 'Dedicated GameServer command changed during preparation.'
    }
    return $OriginalText.Substring(0, $index) + $newLine +
        $OriginalText.Substring($index + $line.Length)
}

function Get-SMBRuntimeJsonLineValue {
    param([AllowEmptyString()][string]$LineText)
    $trimmed = $LineText.Trim()
    if ($trimmed.EndsWith(',')) {
        $trimmed = $trimmed.Substring(0, $trimmed.Length - 1).TrimEnd()
    }
    if ($trimmed.Length -lt 2 -or -not $trimmed.StartsWith('"') -or -not $trimmed.EndsWith('"')) {
        return $null
    }
    try {
        $parsed = ConvertFrom-SMBRuntimeJson -Text ('{"v":' + $trimmed + '}')
        if ($null -ne $parsed -and $parsed.v -is [string]) {
            return [string]$parsed.v
        }
    }
    catch {
        return $null
    }
    return $null
}

function Remove-SMBRuntimeOwnedJsonLines {
    param(
        [Parameter(Mandatory = $true)][byte[]]$Bytes,
        [Parameter(Mandatory = $true)][AllowEmptyCollection()][string[]]$OwnedValues
    )
    $decoder = [Text.UTF8Encoding]::new($false, $false)
    $lines = [Collections.Generic.List[byte[]]]::new()
    $start = 0
    for ($index = 0; $index -lt $Bytes.Length; $index++) {
        if ($Bytes[$index] -eq 10) {
            $lines.Add([byte[]]$Bytes[$start..$index])
            $start = $index + 1
        }
    }
    if ($start -lt $Bytes.Length) {
        $lines.Add([byte[]]$Bytes[$start..($Bytes.Length - 1)])
    }
    $kept = [Collections.Generic.List[byte[]]]::new()
    foreach ($line in $lines) {
        $text = $decoder.GetString($line)
        $value = Get-SMBRuntimeJsonLineValue -LineText $text
        if ($null -eq $value -or -not ($OwnedValues -ccontains $value)) {
            $kept.Add($line)
            continue
        }
        if ($text.Trim().EndsWith(',')) {
            continue
        }
        for ($back = $kept.Count - 1; $back -ge 0; $back--) {
            $previous = $kept[$back]
            $previousText = $decoder.GetString($previous)
            if ([string]::IsNullOrWhiteSpace($previousText)) {
                continue
            }
            if ($previousText.TrimEnd().EndsWith(',')) {
                $comma = [Array]::LastIndexOf($previous, [byte]44)
                if ($comma -le 0) {
                    break
                }
                $kept[$back] = [byte[]]@($previous[0..($comma - 1)] +
                    $(if ($comma + 1 -lt $previous.Length) { $previous[($comma + 1)..($previous.Length - 1)] } else { @() }))
            }
            break
        }
    }
    $output = [Collections.Generic.List[byte]]::new()
    foreach ($line in $kept) {
        $output.AddRange($line)
    }
    return ,$output.ToArray()
}

function ConvertFrom-SMBRuntimeLauncherBytes {
    param([Parameter(Mandatory = $true)][byte[]]$Bytes)
    $reader = [IO.StreamReader]::new([IO.MemoryStream]::new($Bytes), [Text.UTF8Encoding]::new($false), $true)
    try {
        return $reader.ReadToEnd()
    }
    finally {
        $reader.Dispose()
    }
}

function Get-SMBRuntimeUninstalledJsonBytes {
    param(
        [Parameter(Mandatory = $true)][byte[]]$Bytes,
        [Parameter(Mandatory = $true)][string]$Text,
        [Parameter(Mandatory = $true)][object]$State
    )
    $ownedVm = @(@($State.ownedAgents) + @($State.runtimeProperties) + @($State.bridgeAgents) |
        ForEach-Object { [string]$_ })
    $ownedClasspath = @($State.ownedClasspathEntries | ForEach-Object { [string]$_ })
    $expected = ConvertFrom-SMBRuntimeJson -Text $Text
    $expected.vmArgs = @(@($expected.vmArgs) | Where-Object { -not ($ownedVm -ccontains [string]$_) })
    $expected.classpath = @(@($expected.classpath) | Where-Object { -not ($ownedClasspath -ccontains [string]$_) })
    $expectedCompact = $expected | ConvertTo-Json -Depth 32 -Compress
    $lineBytes = Remove-SMBRuntimeOwnedJsonLines -Bytes $Bytes -OwnedValues @($ownedVm + $ownedClasspath)
    $mode = 'lines'
    try {
        $lineCompact = ConvertFrom-SMBRuntimeJson -Text (ConvertFrom-SMBRuntimeLauncherBytes -Bytes $lineBytes) |
            ConvertTo-Json -Depth 32 -Compress
    }
    catch {
        $lineCompact = $null
    }
    if ($lineCompact -cne $expectedCompact) {
        $lineBytes = [Text.UTF8Encoding]::new($false).GetBytes(($expected | ConvertTo-Json -Depth 32) +
            [Environment]::NewLine)
        $mode = 'rewritten'
    }
    return [ordered]@{ bytes = $lineBytes; compact = $expectedCompact; mode = $mode }
}

function Test-SMBRuntimeLauncherJsonReadable {
    param([AllowEmptyString()][string]$Text)
    try {
        $value = ConvertFrom-SMBRuntimeJson -Text $Text
        return $null -ne $value -and $null -ne $value.PSObject.Properties['vmArgs'] -and
            $null -ne $value.PSObject.Properties['classpath'] -and
            $null -ne $value.vmArgs -and $null -ne $value.classpath
    }
    catch {
        return $false
    }
}

function Restore-SMBRuntimeUnreadableLauncher {
    param(
        [Parameter(Mandatory = $true)][string]$LauncherPath,
        [Parameter(Mandatory = $true)][string]$ReceiptPathValue,
        [Parameter(Mandatory = $true)][string]$BackupRootValue,
        [Parameter(Mandatory = $true)][byte[]]$LauncherBytes
    )
    $failure = 'ProjectZomboid64.json is unreadable and there is no verified SMB Runtime backup of it. What to do: in ' +
        'Steam, right-click Project Zomboid, Properties, Installed Files, Verify integrity of game files, then run ' +
        'UNINSTALL.cmd again. Nothing was changed.'
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        throw $failure
    }
    try {
        $value = ConvertFrom-SMBRuntimeJson -Text ([IO.File]::ReadAllText($ReceiptPathValue))
        $backup = Get-SMBRuntimeFullPath ([string]$value.baselineBackup)
        $allowed = Get-SMBRuntimeFullPath $BackupRootValue
        $valid = [string]$value.schema -eq 'smb-runtime-target-receipt-v1' -and
            [string]$value.target -eq 'Client' -and
            (Get-SMBRuntimeFullPath ([string]$value.launcher)).Equals(
                (Get-SMBRuntimeFullPath $LauncherPath), [StringComparison]::OrdinalIgnoreCase) -and
            $backup.StartsWith($allowed + '\', [StringComparison]::OrdinalIgnoreCase) -and
            (Test-Path -LiteralPath $backup -PathType Leaf) -and
            (Get-SMBRuntimeSha256 $backup) -eq ([string]$value.baselineLauncherSha256).ToUpperInvariant()
    }
    catch {
        $valid = $false
    }
    if (-not $valid -or -not (Test-SMBRuntimeLauncherJsonReadable -Text ([IO.File]::ReadAllText($backup)))) {
        throw $failure
    }
    $audit = Get-SMBRuntimeActiveProcessAudit
    if (-not [string]::IsNullOrWhiteSpace([string]$audit.error)) {
        throw "Unable to audit active Java processes safely: $($audit.error)"
    }
    if (@($audit.processIds).Count -gt 0) {
        throw "Close Project Zomboid before Uninstall. Active PID(s): $(@($audit.processIds) -join ',')"
    }
    $saved = Join-Path $allowed ([DateTimeOffset]::Now.ToString('yyyyMMdd-HHmmss-fff') + '-unreadable-' +
        (Split-Path -Leaf $LauncherPath))
    Set-SMBRuntimeBytesAtomic -PathValue $saved -Bytes $LauncherBytes
    Set-SMBRuntimeBytesAtomic -PathValue $LauncherPath -Bytes ([IO.File]::ReadAllBytes($backup))
    return $saved
}

function Get-SMBRuntimeActiveProcessAudit {
    $ids = [Collections.Generic.HashSet[int]]::new()
    Get-Process -Name 'ProjectZomboid64' -ErrorAction SilentlyContinue |
        ForEach-Object { $null = $ids.Add($_.Id) }
    $errorValue = ''
    try {
        Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" |
            Where-Object {
                $_.CommandLine -match '(?i)(?:^|\s)zombie\.(?:gameStates\.MainScreenState|network\.GameServer)(?:\s|$)'
            } |
            ForEach-Object { $null = $ids.Add([int]$_.ProcessId) }
    }
    catch {
        $errorValue = $_.Exception.Message
    }
    return [ordered]@{
        processIds = @($ids | Sort-Object)
        error = $errorValue
    }
}

function Invoke-SMBRuntimeBootstrapPreflight {
    param(
        [Parameter(Mandatory = $true)][string]$GameRootValue,
        [Parameter(Mandatory = $true)][string]$BootstrapPath,
        [Parameter(Mandatory = $true)][string]$GameJarPath,
        [Parameter(Mandatory = $true)][string]$ExpectedGameProfile
    )
    $java = Get-SMBRuntimeFullPath (Join-Path $GameRootValue 'jre64\bin\java.exe')
    if (-not (Test-Path -LiteralPath $java -PathType Leaf)) {
        throw "Bundled game Java is missing: $java"
    }
    Assert-SMBRuntimeSafeExistingChain $java
    $info = [Diagnostics.ProcessStartInfo]::new()
    $info.FileName = $java
    $info.WorkingDirectory = $GameRootValue
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $info.Arguments = '-javaagent:"' + $BootstrapPath + '" ' +
        '-Dsmb.runtime.gameJar="' + $GameJarPath + '" ' +
        '-Dsmb.runtime.mode=off -version'
    $process = [Diagnostics.Process]::new()
    $process.StartInfo = $info
    try {
        if (-not $process.Start()) {
            throw 'Bootstrap preflight process did not start.'
        }
        $stdoutTask = $process.StandardOutput.ReadToEndAsync()
        $stderrTask = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(30000)) {
            try { $process.Kill() } catch {}
            throw 'Bootstrap preflight exceeded 30 seconds.'
        }
        $stdout = $stdoutTask.GetAwaiter().GetResult()
        $stderr = $stderrTask.GetAwaiter().GetResult()
        $combined = $stdout + [Environment]::NewLine + $stderr
        $loaded = $combined.IndexOf(
            '[SMB Runtime Bootstrap] event=bootstrap_core_loaded',
            [StringComparison]::Ordinal) -ge 0
        $profileMatches = [regex]::Matches($combined,
            '(?m)^\[SMB Runtime Bootstrap\] event=bootstrap_game_profile version=\S+ profile=(\S+) gameBuild=(\S+)')
        $selectedProfile = if ($profileMatches.Count -eq 1) {
            $profileMatches[0].Groups[1].Value
        } else { '' }
        $selectedBuild = if ($profileMatches.Count -eq 1) {
            $profileMatches[0].Groups[2].Value
        } else { '' }
        return [ordered]@{
            java = $java
            exitCode = $process.ExitCode
            coreLoaded = $loaded
            gameProfile = $selectedProfile
            gameBuild = $selectedBuild
            stdout = $stdout.Trim()
            stderr = $stderr.Trim()
            passed = $process.ExitCode -eq 0 -and $loaded -and
                $selectedProfile -ceq $ExpectedGameProfile
        }
    }
    finally {
        $process.Dispose()
    }
}

function Get-SMBRuntimeFileSnapshot {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    if (Test-Path -LiteralPath $PathValue -PathType Leaf) {
        return [ordered]@{
            exists = $true
            kind = 'file'
            bytes = [IO.File]::ReadAllBytes($PathValue)
            sha256 = Get-SMBRuntimeSha256 $PathValue
        }
    }
    if (Test-Path -LiteralPath $PathValue -PathType Container) {
        return [ordered]@{
            exists = $true
            kind = 'directory'
            bytes = $null
            sha256 = $null
        }
    }
    return [ordered]@{
        exists = $false
        kind = 'missing'
        bytes = $null
        sha256 = $null
    }
}

function Set-SMBRuntimeBytesAtomic {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][byte[]]$Bytes
    )
    $parent = Split-Path -Parent $PathValue
    [IO.Directory]::CreateDirectory($parent) | Out-Null
    $temporary = Join-Path $parent ('.' + [Guid]::NewGuid().ToString('N') + '.tmp')
    $replaceBackup = Join-Path $parent ('.' + [Guid]::NewGuid().ToString('N') + '.replace')
    try {
        [IO.File]::WriteAllBytes($temporary, $Bytes)
        if (Test-Path -LiteralPath $PathValue -PathType Leaf) {
            [IO.File]::Replace($temporary, $PathValue, $replaceBackup, $true)
            Remove-Item -LiteralPath $replaceBackup -Force -ErrorAction SilentlyContinue
        }
        else {
            [IO.File]::Move($temporary, $PathValue)
        }
    }
    finally {
        Remove-Item -LiteralPath $temporary -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $replaceBackup -Force -ErrorAction SilentlyContinue
    }
}

function New-SMBRuntimeTrackedDirectory {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)]
        [AllowEmptyCollection()]
        [Collections.Generic.List[string]]$CreatedDirectories
    )
    $full = Get-SMBRuntimeFullPath $PathValue
    if (Test-Path -LiteralPath $full -PathType Leaf) {
        throw "A file blocks the required setup directory: $full"
    }
    if (Test-Path -LiteralPath $full -PathType Container) {
        return
    }

    $missing = [Collections.Generic.List[string]]::new()
    $cursor = $full
    while (-not (Test-Path -LiteralPath $cursor)) {
        $missing.Add($cursor)
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            throw "No existing parent for setup directory: $full"
        }
        $cursor = $parent
    }
    if (Test-Path -LiteralPath $cursor -PathType Leaf) {
        throw "A file blocks the required setup directory chain: $cursor"
    }

    try {
        [IO.Directory]::CreateDirectory($full) | Out-Null
    }
    finally {
        foreach ($created in @($missing)) {
            if ((Test-Path -LiteralPath $created -PathType Container) -and
                    -not $CreatedDirectories.Contains($created)) {
                $CreatedDirectories.Add($created)
            }
        }
    }
}

function Get-SMBRuntimeMissingDirectoryChain {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $full = Get-SMBRuntimeFullPath $PathValue
    $missing = [Collections.Generic.List[string]]::new()
    $cursor = $full
    while (-not (Test-Path -LiteralPath $cursor)) {
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            throw "No existing parent for directory: $full"
        }
        $missing.Insert(0, $cursor)
        $cursor = $parent
    }
    if (Test-Path -LiteralPath $cursor -PathType Leaf) {
        throw "A file blocks the directory chain: $cursor"
    }
    return @($missing)
}

function Restore-SMBRuntimeFileSnapshot {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][object]$Snapshot
    )
    if ([string]$Snapshot.kind -eq 'file') {
        if (Test-Path -LiteralPath $PathValue -PathType Container) {
            throw "Cannot restore file snapshot over a directory: $PathValue"
        }
        Set-SMBRuntimeBytesAtomic -PathValue $PathValue -Bytes $Snapshot.bytes
    }
    elseif ([string]$Snapshot.kind -eq 'directory') {
        if (Test-Path -LiteralPath $PathValue -PathType Leaf) {
            Remove-Item -LiteralPath $PathValue -Force
        }
        [IO.Directory]::CreateDirectory($PathValue) | Out-Null
    }
    elseif (Test-Path -LiteralPath $PathValue) {
        if (Test-Path -LiteralPath $PathValue -PathType Container) {
            Remove-Item -LiteralPath $PathValue -Force
        }
        else {
            Remove-Item -LiteralPath $PathValue -Force
        }
    }
}

function Test-SMBRuntimeFileSnapshotRestored {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][object]$Snapshot
    )
    if ([string]$Snapshot.kind -eq 'file') {
        return (Test-Path -LiteralPath $PathValue -PathType Leaf) -and
            (Get-SMBRuntimeSha256 $PathValue) -eq [string]$Snapshot.sha256
    }
    if ([string]$Snapshot.kind -eq 'directory') {
        return Test-Path -LiteralPath $PathValue -PathType Container
    }
    return -not (Test-Path -LiteralPath $PathValue)
}

function Set-SMBRuntimeJsonAtomic {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [Parameter(Mandatory = $true)][object]$Value
    )
    $text = ($Value | ConvertTo-Json -Depth 12) + [Environment]::NewLine
    $bytes = [Text.UTF8Encoding]::new($false).GetBytes($text)
    Set-SMBRuntimeBytesAtomic -PathValue $PathValue -Bytes $bytes
}

function Get-SMBRuntimeModuleSearchRoots {
    param(
        [Parameter(Mandatory = $true)][string]$RuntimeRootValue,
        [Parameter(Mandatory = $true)][string]$GameRootValue
    )
    $result = [Collections.Generic.List[string]]::new()
    $seen = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    $addRoot = {
        param([string]$Candidate)
        if ([string]::IsNullOrWhiteSpace($Candidate)) {
            return
        }
        $full = Get-SMBRuntimeFullPath $Candidate
        if (-not (Test-Path -LiteralPath $full -PathType Container)) {
            return
        }
        Assert-SMBRuntimeSafeExistingChain $full
        if ($seen.Add($full) -and $result.Count -lt 8) {
            $result.Add($full)
        }
    }

    $runtime = Get-SMBRuntimeFullPath $RuntimeRootValue
    $cursor = $runtime
    while (-not [string]::IsNullOrWhiteSpace($cursor)) {
        $leaf = Split-Path -Leaf $cursor
        if ($leaf.Equals('Workshop',
                [StringComparison]::OrdinalIgnoreCase)) {
            & $addRoot $cursor
            & $addRoot (Join-Path (Split-Path -Parent $cursor) 'mods')
        }
        elseif ($leaf.Equals('mods',
                [StringComparison]::OrdinalIgnoreCase)) {
            & $addRoot $cursor
        }
        $parent = Split-Path -Parent $cursor
        if ([string]::IsNullOrWhiteSpace($parent) -or $parent -eq $cursor) {
            break
        }
        $cursor = $parent
    }

    $game = Get-SMBRuntimeFullPath $GameRootValue
    $common = Split-Path -Parent $game
    $steamApps = if ((Split-Path -Leaf $common).Equals('common',
            [StringComparison]::OrdinalIgnoreCase)) {
        Split-Path -Parent $common
    }
    else {
        ''
    }
    if (-not [string]::IsNullOrWhiteSpace($steamApps)) {
        & $addRoot (Join-Path $steamApps `
            "workshop\content\$SMB_RUNTIME_GAME_APP_ID")
    }
    & $addRoot (Join-Path $game `
        "steamapps\workshop\content\$SMB_RUNTIME_GAME_APP_ID")
    if (-not [string]::IsNullOrWhiteSpace($env:USERPROFILE)) {
        & $addRoot (Join-Path $env:USERPROFILE 'Zomboid\mods')
        & $addRoot (Join-Path $env:USERPROFILE `
            'Zomboid_B42_Unstable\mods')
    }
    return @($result)
}

function Get-SMBRuntimeBootstrapConfigState {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [string]$ExpectedCoreRoot = ''
    )
    $state = [ordered]@{
        exists = Test-Path -LiteralPath $PathValue -PathType Leaf
        valid = $false
        coreRoot = $null
        moduleSearchRoots = @()
        error = 'missing'
    }
    if (-not [bool]$state.exists) {
        return $state
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($PathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            throw 'size_invalid'
        }
        $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
        $value = ConvertFrom-SMBRuntimeJson -Text $text
        $actualFields = @($value.PSObject.Properties.Name | Sort-Object)
        if (($actualFields -join '|') -ne `
                'coreRoot|moduleSearchRoots|schema') {
            throw 'fields_invalid'
        }
        if ([string]$value.schema -ne $SMB_RUNTIME_CONFIG_SCHEMA) {
            throw 'schema_invalid'
        }
        $rawCoreRoot = [string]$value.coreRoot
        if (-not [IO.Path]::IsPathRooted($rawCoreRoot)) {
            throw 'core_root_not_absolute'
        }
        $coreRoot = Get-SMBRuntimeFullPath $rawCoreRoot
        Assert-SMBRuntimeSafeExistingChain $coreRoot
        if (-not (Test-Path -LiteralPath $coreRoot -PathType Container)) {
            throw 'core_root_missing'
        }
        if (-not [string]::IsNullOrWhiteSpace($ExpectedCoreRoot) -and
                -not $coreRoot.Equals((Get-SMBRuntimeFullPath $ExpectedCoreRoot),
                    [StringComparison]::OrdinalIgnoreCase)) {
            throw 'core_root_mismatch'
        }
        $rawModuleRoots = @($value.moduleSearchRoots)
        if ($rawModuleRoots.Count -gt 8) {
            throw 'module_search_roots_invalid'
        }
        $moduleRoots = [Collections.Generic.List[string]]::new()
        $seenModuleRoots = [Collections.Generic.HashSet[string]]::new(
            [StringComparer]::OrdinalIgnoreCase)
        foreach ($rawModuleRoot in $rawModuleRoots) {
            $raw = [string]$rawModuleRoot
            if (-not [IO.Path]::IsPathRooted($raw)) {
                throw 'module_search_root_not_absolute'
            }
            $moduleRoot = Get-SMBRuntimeFullPath $raw
            Assert-SMBRuntimeSafeExistingChain $moduleRoot
            if (-not (Test-Path -LiteralPath $moduleRoot `
                    -PathType Container)) {
                throw 'module_search_root_missing'
            }
            if (-not $seenModuleRoots.Add($moduleRoot)) {
                throw 'module_search_root_duplicate'
            }
            $moduleRoots.Add($moduleRoot)
        }
        $state.valid = $true
        $state.coreRoot = $coreRoot
        $state.moduleSearchRoots = @($moduleRoots)
        $state.error = ''
    }
    catch {
        $state.error = $_.Exception.Message
    }
    return $state
}

function Get-SMBRuntimeAcceptedStateStatus {
    param(
        [Parameter(Mandatory = $true)][string]$PathValue,
        [object]$ExpectedReleaseSequence,
        [string]$ExpectedCoreHash = ''
    )
    $status = [ordered]@{
        exists = Test-Path -LiteralPath $PathValue -PathType Leaf
        wellFormed = $false
        exact = $false
        releaseSequence = $null
        coreJarSha256 = $null
        error = 'missing'
    }
    if (-not [bool]$status.exists) {
        return $status
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($PathValue)
        if ($bytes.Length -lt 3 -or $bytes.Length -gt 256) {
            throw 'size_invalid'
        }
        foreach ($byte in $bytes) {
            if ($byte -gt 127) {
                throw 'encoding_invalid'
            }
        }
        $text = [Text.Encoding]::ASCII.GetString($bytes)
        $lines = @([regex]::Split($text, "`n"))
        if ($lines.Count -ne 3 -or $lines[2] -ne '' -or
                $lines[0] -notmatch '^(?:0|[1-9][0-9]{0,18})$' -or
                $lines[1] -notmatch '^[0-9A-F]{64}$') {
            throw 'content_invalid'
        }
        $sequence = [long]0
        if (-not [long]::TryParse($lines[0], [ref]$sequence) -or $sequence -lt 0) {
            throw 'sequence_invalid'
        }
        $status.wellFormed = $true
        $status.releaseSequence = $sequence
        $status.coreJarSha256 = $lines[1]
        $status.error = ''
        if ($null -ne $ExpectedReleaseSequence -and
                $ExpectedCoreHash -match '^[0-9A-F]{64}$') {
            $status.exact = $sequence -eq [long]$ExpectedReleaseSequence -and
                $lines[1] -ceq $ExpectedCoreHash
        }
    }
    catch {
        $status.error = $_.Exception.Message
    }
    return $status
}

function Get-SMBRuntimeInstallationsIndex {
    param([Parameter(Mandatory = $true)][string]$PathValue)
    $state = [ordered]@{
        exists = Test-Path -LiteralPath $PathValue -PathType Leaf
        valid = $false
        entries = @()
        error = 'missing'
    }
    if (-not [bool]$state.exists) {
        return $state
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($PathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 65536) {
            throw 'size_invalid'
        }
        $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
        if ($text -notmatch '"entries"\s*:\s*\[') {
            throw 'entries_not_array'
        }
        $value = ConvertFrom-SMBRuntimeJson -Text $text
        $rootFields = @($value.PSObject.Properties.Name | Sort-Object)
        if (($rootFields -join '|') -ne 'entries|schema' -or
                [string]$value.schema -ne $SMB_RUNTIME_INSTALLATIONS_SCHEMA) {
            throw 'root_invalid'
        }
        $targets = [Collections.Generic.HashSet[string]]::new(
            [StringComparer]::OrdinalIgnoreCase)
        $entries = [Collections.Generic.List[object]]::new()
        foreach ($entry in @($value.entries)) {
            $fields = @($entry.PSObject.Properties.Name | Sort-Object)
            if (($fields -join '|') -ne 'gameRoot|launcher|target') {
                throw 'entry_fields_invalid'
            }
            $targetName = ([string]$entry.target).ToLowerInvariant()
            if ($targetName -notin @('client', 'dedicated') -or
                    -not $targets.Add($targetName)) {
                throw 'entry_target_invalid'
            }
            $gameRootValue = Get-SMBRuntimeFullPath ([string]$entry.gameRoot)
            $launcherValue = Get-SMBRuntimeFullPath ([string]$entry.launcher)
            $launcherNameValues = if ($targetName -eq 'client') {
                @('ProjectZomboid64.json')
            }
            else {
                $SMB_RUNTIME_DEDICATED_LAUNCHER_NAMES
            }
            $launcherAccepted = $false
            foreach ($launcherNameValue in @($launcherNameValues)) {
                $expectedLauncher = Get-SMBRuntimeFullPath (
                    Join-Path $gameRootValue $launcherNameValue)
                if ($launcherValue.Equals($expectedLauncher,
                        [StringComparison]::OrdinalIgnoreCase)) {
                    $launcherAccepted = $true
                }
            }
            if (-not $launcherAccepted) {
                throw 'entry_launcher_invalid'
            }
            $entries.Add([ordered]@{
                target = $targetName
                gameRoot = $gameRootValue
                launcher = $launcherValue
            })
        }
        $state.valid = $true
        $state.entries = @($entries)
        $state.error = ''
    }
    catch {
        $state.error = $_.Exception.Message
    }
    return $state
}

function Get-SMBRuntimeReceiptInstallationEntry {
    param(
        [Parameter(Mandatory = $true)][string]$ReceiptPath,
        [Parameter(Mandatory = $true)][string]$ExpectedTarget,
        [Parameter(Mandatory = $true)][string]$StateRootValue
    )
    if (-not (Test-Path -LiteralPath $ReceiptPath -PathType Leaf)) {
        return $null
    }
    try {
        $targetName = $ExpectedTarget.ToLowerInvariant()
        $launcherNameValues = if ($targetName -eq 'client') {
            @('ProjectZomboid64.json')
        }
        else {
            $SMB_RUNTIME_DEDICATED_LAUNCHER_NAMES
        }
        $targetDisplay = if ($targetName -eq 'client') { 'Client' } else { 'Dedicated' }
        $gameRootValue = Get-SMBRuntimeReceiptGameRoot -ReceiptPath $ReceiptPath `
            -ExpectedTarget $targetDisplay -LauncherNames $launcherNameValues `
            -StateRootValue $StateRootValue
        if ($null -eq $gameRootValue) {
            return $null
        }
        $claimValue = Get-SMBRuntimeReceiptClaim -ReceiptPathValue $ReceiptPath
        if ($null -eq $claimValue) {
            return $null
        }
        $launcherValue = [string]$claimValue.launcher
        return [ordered]@{
            target = $targetName
            gameRoot = $gameRootValue
            launcher = $launcherValue
        }
    }
    catch {
        return $null
    }
}

function Get-SMBRuntimeUpdatedInstallationEntries {
    param(
        [object[]]$Entries = @(),
        [Parameter(Mandatory = $true)][string]$TargetName,
        [object]$Replacement
    )
    $normalizedTarget = $TargetName.ToLowerInvariant()
    $result = [Collections.Generic.List[object]]::new()
    foreach ($entry in @($Entries)) {
        if ($null -eq $entry) {
            continue
        }
        if (([string]$entry.target).ToLowerInvariant() -ne $normalizedTarget) {
            $result.Add($entry)
        }
    }
    if ($null -ne $Replacement) {
        $result.Add($Replacement)
    }
    return @($result | Sort-Object { [string]$_.target })
}

function Get-SMBRuntimeReceiptClaim {
    param([Parameter(Mandatory = $true)][string]$ReceiptPathValue)
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        return $null
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $null
        }
        $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
        $value = ConvertFrom-SMBRuntimeJson -Text $text
        if (-not [IO.Path]::IsPathRooted([string]$value.gameRoot) -or
                -not [IO.Path]::IsPathRooted([string]$value.launcher)) {
            return $null
        }
        return [ordered]@{
            target = ([string]$value.target).ToLowerInvariant()
            gameRoot = Get-SMBRuntimeFullPath ([string]$value.gameRoot)
            launcher = Get-SMBRuntimeFullPath ([string]$value.launcher)
        }
    }
    catch {
        return $null
    }
}

function Get-SMBRuntimeTargetRootConflict {
    param(
        [Parameter(Mandatory = $true)][string]$TargetValue,
        [Parameter(Mandatory = $true)][string]$CurrentGameRoot,
        [Parameter(Mandatory = $true)][string]$CurrentLauncher,
        [Parameter(Mandatory = $true)][object]$InstallationsIndexValue,
        [Parameter(Mandatory = $true)][string]$ReceiptPathValue,
        [object]$StrictReceipt
    )
    $targetName = $TargetValue.ToLowerInvariant()
    $game = Get-SMBRuntimeFullPath $CurrentGameRoot
    $launcher = Get-SMBRuntimeFullPath $CurrentLauncher
    $reasons = [Collections.Generic.List[string]]::new()
    $claimedRoots = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    $releasedRoots = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)

    if ([bool]$InstallationsIndexValue.valid) {
        foreach ($entry in @($InstallationsIndexValue.entries | Where-Object {
                ([string]$_.target).ToLowerInvariant() -eq $targetName
            })) {
            $entryRoot = Get-SMBRuntimeFullPath ([string]$entry.gameRoot)
            $entryLauncher = Get-SMBRuntimeFullPath ([string]$entry.launcher)
            if (-not $entryRoot.Equals($game,
                        [StringComparison]::OrdinalIgnoreCase) -or
                    -not $entryLauncher.Equals($launcher,
                        [StringComparison]::OrdinalIgnoreCase)) {
                if (-not (Test-Path -LiteralPath $entryLauncher -PathType Leaf)) {
                    $null = $releasedRoots.Add($entryRoot)
                    continue
                }
                $reasons.Add('installations_index_target_points_to_other_game_root')
            }
            $null = $claimedRoots.Add($entryRoot)
        }
    }

    $claim = if ($null -ne $StrictReceipt) {
        [ordered]@{
            target = ([string]$StrictReceipt.target).ToLowerInvariant()
            gameRoot = Get-SMBRuntimeFullPath ([string]$StrictReceipt.gameRoot)
            launcher = Get-SMBRuntimeFullPath ([string]$StrictReceipt.launcher)
        }
    }
    else {
        Get-SMBRuntimeReceiptClaim -ReceiptPathValue $ReceiptPathValue
    }
    if ($null -ne $claim -and [string]$claim.target -eq $targetName) {
        $claimOther = -not ([string]$claim.gameRoot).Equals($game,
                    [StringComparison]::OrdinalIgnoreCase) -or
                -not ([string]$claim.launcher).Equals($launcher,
                    [StringComparison]::OrdinalIgnoreCase)
        if ($claimOther -and
                -not (Test-Path -LiteralPath ([string]$claim.launcher) -PathType Leaf)) {
            $null = $releasedRoots.Add([string]$claim.gameRoot)
        }
        else {
            $null = $claimedRoots.Add([string]$claim.gameRoot)
            if ($claimOther) {
                $reasons.Add('target_receipt_points_to_other_game_root')
            }
        }
    }
    foreach ($claimedRoot in @($claimedRoots)) {
        $null = $releasedRoots.Remove($claimedRoot)
    }

    return [ordered]@{
        conflict = $reasons.Count -gt 0
        reasons = @($reasons | Select-Object -Unique)
        claimedGameRoots = @($claimedRoots | Sort-Object)
        releasedGameRoots = @($releasedRoots | Sort-Object)
        receiptUntrusted = (Test-Path -LiteralPath $ReceiptPathValue) -and
            $null -eq $StrictReceipt
        indexUntrusted = [bool]$InstallationsIndexValue.exists -and
            -not [bool]$InstallationsIndexValue.valid
    }
}

function Get-SMBRuntimeReleasedReceiptBaseline {
    param(
        [Parameter(Mandatory = $true)][string]$ReceiptPathValue,
        [Parameter(Mandatory = $true)][string]$ExpectedTarget,
        [Parameter(Mandatory = $true)][string]$BackupRootValue,
        [Parameter(Mandatory = $true)][string]$LauncherSha256
    )
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        return $null
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $null
        }
        $value = ConvertFrom-SMBRuntimeJson -Text (
            [Text.UTF8Encoding]::new($false, $true).GetString($bytes))
        if ([string]$value.schema -ne 'smb-runtime-target-receipt-v1' -or
                [string]$value.target -ne $ExpectedTarget -or
                ([string]$value.managedLauncherSha256).ToUpperInvariant() -ne $LauncherSha256 -or
                -not [IO.Path]::IsPathRooted([string]$value.baselineBackup)) {
            return $null
        }
        $backup = Get-SMBRuntimeFullPath ([string]$value.baselineBackup)
        $root = Get-SMBRuntimeFullPath $BackupRootValue
        if (-not $backup.StartsWith($root + '\', [StringComparison]::OrdinalIgnoreCase) -or
                -not (Test-Path -LiteralPath $backup -PathType Leaf)) {
            return $null
        }
        Assert-SMBRuntimeSafeExistingChain $backup
        $hash = ([string]$value.baselineLauncherSha256).ToUpperInvariant()
        if ((Get-SMBRuntimeSha256 $backup) -ne $hash) {
            return $null
        }
        return [ordered]@{ path = $backup; sha256 = $hash }
    }
    catch {
        return $null
    }
}

function Get-SMBRuntimeForeignAgentArguments {
    param(
        [Parameter(Mandatory = $true)][object]$LauncherStateValue,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths
    )
    $foreign = [Collections.Generic.List[string]]::new()
    foreach ($argument in @($LauncherStateValue.otherAgents)) {
        $value = [string]$argument
        if ($value.StartsWith('-Djava.system.class.loader=',
                [StringComparison]::OrdinalIgnoreCase)) {
            $foreign.Add($value)
            continue
        }
        if (-not $value.StartsWith('-javaagent:',
                [StringComparison]::OrdinalIgnoreCase)) {
            continue
        }
        $raw = $value.Substring('-javaagent:'.Length)
        if ($raw.Length -ge 2 -and $raw.StartsWith('"') -and $raw.EndsWith('"')) {
            $raw = $raw.Substring(1, $raw.Length - 2)
        }
        try {
            $candidate = Get-SMBRuntimeFullPath ($raw -replace '/', '\')
            $leaf = Split-Path -Leaf $candidate
            $knownContract = $leaf.Equals('SMB_Runtime-bootstrap.jar',
                    [StringComparison]::OrdinalIgnoreCase) -or
                ($leaf.Equals('SMB_Runtime-agent.jar',
                        [StringComparison]::OrdinalIgnoreCase) -and
                    $candidate -match '(?i)\\42\\media\\java\\client\\SMB_Runtime-agent\.jar$')
            if ($knownContract -and -not (Test-SMBRuntimeOwnedAgentArgument `
                    -Value $value -OwnedAgentPaths $OwnedAgentPaths)) {
                $foreign.Add($value)
            }
        }
        catch {
            continue
        }
    }
    if (@($LauncherStateValue.runtimeProperties).Count -gt 0 -and
            @($LauncherStateValue.ownedAgents).Count -eq 0) {
        foreach ($property in @($LauncherStateValue.runtimeProperties)) {
            $foreign.Add([string]$property)
        }
    }
    foreach ($classpathEntry in @($LauncherStateValue.classpath)) {
        $value = [string]$classpathEntry
        if ($value -match '(?i)(?:^|[\\/])SMB_Runtime-bootstrap\.jar$' -and
                -not (Test-SMBRuntimeOwnedClasspathEntry -Value $value `
                    -OwnedAgentPaths $OwnedAgentPaths)) {
            $foreign.Add('classpath:' + $value)
        }
    }
    return @($foreign | Select-Object -Unique)
}

function Test-SMBRuntimeReceiptCompanions {
    param(
        [AllowNull()][object]$Value,
        [Parameter(Mandatory = $true)][string]$GameRootValue,
        [Parameter(Mandatory = $true)][string]$AllowedBackupRoot
    )
    if ($null -eq $Value) {
        return $false
    }
    $entries = @($Value)
    if ($entries.Count -lt 1 -or $entries.Count -gt 4) {
        return $false
    }
    $seen = [Collections.Generic.HashSet[string]]::new(
        [StringComparer]::OrdinalIgnoreCase)
    foreach ($entry in $entries) {
        if ($null -eq $entry -or $entry -is [string] -or $entry -is [ValueType]) {
            return $false
        }
        $fields = @($entry.PSObject.Properties.Name | Sort-Object)
        if (($fields -join '|') -ne
                'baselineBackup|baselineLauncherSha256|launcher|managedLauncherSha256') {
            return $false
        }
        if (-not [IO.Path]::IsPathRooted([string]$entry.launcher) -or
                -not [IO.Path]::IsPathRooted([string]$entry.baselineBackup) -or
                [string]$entry.baselineLauncherSha256 -notmatch '^[0-9A-Fa-f]{64}$' -or
                [string]$entry.managedLauncherSha256 -notmatch '^[0-9A-Fa-f]{64}$') {
            return $false
        }
        $companionPath = Get-SMBRuntimeFullPath ([string]$entry.launcher)
        $leaf = Split-Path -Leaf $companionPath
        if (@($SMB_RUNTIME_STEAM_DEDICATED_COMPANIONS | Where-Object {
                    $_.Equals($leaf, [StringComparison]::OrdinalIgnoreCase)
                }).Count -ne 1 -or
                -not (Split-Path -Parent $companionPath).Equals($GameRootValue,
                    [StringComparison]::OrdinalIgnoreCase) -or
                -not $seen.Add($companionPath)) {
            return $false
        }
        $companionBackup = Get-SMBRuntimeFullPath ([string]$entry.baselineBackup)
        if (-not $companionBackup.StartsWith($AllowedBackupRoot + '\',
                    [StringComparison]::OrdinalIgnoreCase) -or
                -not (Test-Path -LiteralPath $companionBackup -PathType Leaf) -or
                (Get-SMBRuntimeSha256 $companionBackup) -ne
                    ([string]$entry.baselineLauncherSha256).ToUpperInvariant()) {
            return $false
        }
    }
    return $true
}

function Get-SMBRuntimeReceiptCompanionSource {
    param(
        [Parameter(Mandatory = $true)][string]$ReceiptPathValue,
        [Parameter(Mandatory = $true)][string]$GameRootValue,
        [Parameter(Mandatory = $true)][string]$AllowedBackupRoot
    )
    if (-not (Test-Path -LiteralPath $ReceiptPathValue -PathType Leaf)) {
        return $null
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPathValue)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $null
        }
        $value = ConvertFrom-SMBRuntimeJson -Text (
            [Text.UTF8Encoding]::new($false, $true).GetString($bytes))
        if ([string]$value.schema -ne 'smb-runtime-target-receipt-v1' -or
                [string]$value.target -ne 'Dedicated' -or
                $value.PSObject.Properties.Name -notcontains $SMB_RUNTIME_RECEIPT_COMPANION_FIELD -or
                -not [IO.Path]::IsPathRooted([string]$value.gameRoot) -or
                -not (Get-SMBRuntimeFullPath ([string]$value.gameRoot)).Equals($GameRootValue,
                    [StringComparison]::OrdinalIgnoreCase)) {
            return $null
        }
        if (-not (Test-SMBRuntimeReceiptCompanions `
                -Value $value.$SMB_RUNTIME_RECEIPT_COMPANION_FIELD `
                -GameRootValue $GameRootValue -AllowedBackupRoot $AllowedBackupRoot)) {
            return $null
        }
        return $value
    }
    catch {
        return $null
    }
}

function Get-SMBRuntimeReceiptCompanionEntry {
    param(
        [AllowNull()][object]$ReceiptValue,
        [Parameter(Mandatory = $true)][string]$LauncherPath
    )
    if ($null -eq $ReceiptValue -or
            $ReceiptValue.PSObject.Properties.Name -notcontains $SMB_RUNTIME_RECEIPT_COMPANION_FIELD) {
        return $null
    }
    foreach ($entry in @($ReceiptValue.$SMB_RUNTIME_RECEIPT_COMPANION_FIELD)) {
        try {
            if ((Get-SMBRuntimeFullPath ([string]$entry.launcher)).Equals(
                    (Get-SMBRuntimeFullPath $LauncherPath),
                    [StringComparison]::OrdinalIgnoreCase)) {
                return $entry
            }
        }
        catch {
            continue
        }
    }
    return $null
}

function Get-SMBRuntimeCompanionStates {
    param(
        [string[]]$CompanionPaths = @(),
        [Parameter(Mandatory = $true)][string]$LauncherFormatValue,
        [Parameter(Mandatory = $true)][string]$DesiredAgent,
        [Parameter(Mandatory = $true)][string]$DesiredMode,
        [Parameter(Mandatory = $true)][string]$DesiredGame,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths,
        [string]$BridgeJarPath = '',
        [bool]$BridgeDesired = $false,
        [AllowNull()][object]$ReceiptValue
    )
    $states = [Collections.Generic.List[object]]::new()
    foreach ($companionPath in @($CompanionPaths)) {
        if ([string]::IsNullOrWhiteSpace($companionPath)) {
            continue
        }
        $companionBytes = [IO.File]::ReadAllBytes($companionPath)
        $companionText = [IO.File]::ReadAllText($companionPath)
        $companionState = Get-SMBRuntimeLauncherState -Text $companionText `
            -Format $LauncherFormatValue -DesiredAgent $DesiredAgent `
            -DesiredMode $DesiredMode -DesiredGame $DesiredGame `
            -OwnedAgentPaths $OwnedAgentPaths -BridgeDllPath '' `
            -BridgeDesired $BridgeDesired -BridgeJarPath $BridgeJarPath
        $companionHash = Get-SMBRuntimeBytesSha256 $companionBytes
        $companionEntry = Get-SMBRuntimeReceiptCompanionEntry `
            -ReceiptValue $ReceiptValue -LauncherPath $companionPath
        $states.Add([ordered]@{
            launcher = $companionPath
            bytes = $companionBytes
            text = $companionText
            sha256 = $companionHash
            state = $companionState
            receiptEntry = $companionEntry
            receiptManagedExact = $null -ne $companionEntry -and
                ([string]$companionEntry.managedLauncherSha256).ToUpperInvariant() -eq
                    $companionHash
            footprint = @($companionState.ownedAgents).Count -gt 0 -or
                @($companionState.bridgeAgents).Count -gt 0 -or
                @($companionState.runtimeProperties).Count -gt 0
        })
    }
    return @($states)
}

function Get-SMBRuntimeReceipt {
    param(
        [Parameter(Mandatory = $true)][string]$ReceiptPath,
        [Parameter(Mandatory = $true)][string]$ExpectedTarget,
        [Parameter(Mandatory = $true)][string]$ExpectedLauncher,
        [Parameter(Mandatory = $true)][string]$StateRootValue,
        [string]$ExpectedStableBootstrap = '',
        [string]$ExpectedStableSha256 = '',
        [string]$ExpectedCoreRoot = '',
        [string]$ExpectedCoreSha256 = '',
        [long]$ExpectedReleaseSequence = -1,
        [switch]$AllowCoreUpdate,
        [switch]$AllowMissingCoreRoot
    )
    if (-not (Test-Path -LiteralPath $ReceiptPath -PathType Leaf)) {
        return $null
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPath)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $null
        }
        $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
        $value = ConvertFrom-SMBRuntimeJson -Text $text
        $required = @('schema', 'target', 'gameRoot', 'launcher',
            'launcherFormat', 'baselineBackup', 'baselineLauncherSha256',
            'managedLauncherSha256', 'stableBootstrap',
            'stableBootstrapSha256', 'coreRoot', 'coreJarSha256',
            'releaseSequence', 'installedAt', 'lastAction')
        $actual = @($value.PSObject.Properties.Name | Sort-Object)
        $hasCompanions = $actual -contains $SMB_RUNTIME_RECEIPT_COMPANION_FIELD
        if ($hasCompanions) {
            if ($ExpectedTarget -ne 'Dedicated') {
                return $null
            }
            $actual = @($actual | Where-Object { $_ -ne $SMB_RUNTIME_RECEIPT_COMPANION_FIELD })
        }
        $bridgeFields = if ($ExpectedTarget -eq 'Dedicated') {
            $SMB_RUNTIME_RECEIPT_DEDICATED_BRIDGE_FIELDS
        } else { $SMB_RUNTIME_RECEIPT_BRIDGE_FIELDS }
        $withBridge = @($required + $bridgeFields | Sort-Object)
        $withMods3D = @($required + $SMB_RUNTIME_RECEIPT_MODS3D_FIELDS | Sort-Object)
        $mods3DReceipt = $ExpectedTarget -ne 'Dedicated' -and
            ($actual -join '|') -eq ($withMods3D -join '|')
        if (($actual -join '|') -ne (($required | Sort-Object) -join '|') -and
                ($actual -join '|') -ne ($withBridge -join '|') -and
                -not $mods3DReceipt) {
            return $null
        }
        $bridgeReceipt = (($actual -join '|') -eq ($withBridge -join '|')) -or $mods3DReceipt
        if ($mods3DReceipt -and $value.mods3D -isnot [bool]) {
            return $null
        }
        if ($bridgeReceipt -and
                ($value.instrumentBridge -isnot [bool] -or
                    -not [bool]$value.instrumentBridge -or
                    ($ExpectedTarget -ne 'Dedicated' -and
                        [string]$value.instrumentDllSha256 -notmatch '^[0-9A-Fa-f]{64}$') -or
                    [string]$value.instrumentJarSha256 -notmatch '^[0-9A-Fa-f]{64}$')) {
            return $null
        }
        if ([string]$value.schema -ne 'smb-runtime-target-receipt-v1' -or
                [string]$value.target -ne $ExpectedTarget -or
                [string]$value.launcher -ne $ExpectedLauncher) {
            return $null
        }
        if ([string]$value.baselineLauncherSha256 -notmatch '^[0-9A-Fa-f]{64}$' -or
                [string]$value.managedLauncherSha256 -notmatch '^[0-9A-Fa-f]{64}$' -or
                [string]$value.stableBootstrapSha256 -notmatch '^[0-9A-Fa-f]{64}$' -or
                [string]$value.coreJarSha256 -notmatch '^[0-9A-Fa-f]{64}$') {
            return $null
        }
        $sequence = [long]0
        if (-not [long]::TryParse([string]$value.releaseSequence,
                [ref]$sequence) -or $sequence -lt 0) {
            return $null
        }
        $installedAtValue = [DateTimeOffset]::MinValue
        if (-not [DateTimeOffset]::TryParseExact([string]$value.installedAt,
                'o', [Globalization.CultureInfo]::InvariantCulture,
                [Globalization.DateTimeStyles]::RoundtripKind,
                [ref]$installedAtValue)) {
            return $null
        }
        $expectedFormat = if ($ExpectedTarget -eq 'Client') { 'json' } else { 'batch' }
        if ([string]$value.launcherFormat -ne $expectedFormat -or
                [string]$value.lastAction -notin @('Install', 'Repair')) {
            return $null
        }
        $gameRootValue = Get-SMBRuntimeFullPath ([string]$value.gameRoot)
        if (-not [IO.Path]::IsPathRooted([string]$value.gameRoot) -or
                -not (Test-Path -LiteralPath $gameRootValue -PathType Container)) {
            return $null
        }
        if (-not (Get-SMBRuntimeFullPath $ExpectedLauncher).StartsWith(
                $gameRootValue + '\', [StringComparison]::OrdinalIgnoreCase)) {
            return $null
        }
        if (-not (Test-Path -LiteralPath $ExpectedLauncher -PathType Leaf)) {
            return $null
        }
        if (-not [IO.Path]::IsPathRooted([string]$value.launcher) -or
                -not [IO.Path]::IsPathRooted([string]$value.baselineBackup) -or
                -not [IO.Path]::IsPathRooted([string]$value.stableBootstrap) -or
                -not [IO.Path]::IsPathRooted([string]$value.coreRoot)) {
            return $null
        }
        $expectedStables = @(Get-SMBRuntimeStableRootCandidates -StateRootValue $StateRootValue |
            ForEach-Object { Get-SMBRuntimeFullPath (Join-Path $_ 'SMB_Runtime-bootstrap.jar') })
        $stablePath = Get-SMBRuntimeFullPath ([string]$value.stableBootstrap)
        if (@($expectedStables | Where-Object {
                $stablePath.Equals([string]$_, [StringComparison]::OrdinalIgnoreCase)
            }).Count -eq 0) {
            return $null
        }
        if (-not (Test-Path -LiteralPath $stablePath -PathType Leaf) -or
                (Get-SMBRuntimeSha256 $stablePath) -ne
                    ([string]$value.stableBootstrapSha256).ToUpperInvariant()) {
            return $null
        }
        if ($bridgeReceipt -and $ExpectedTarget -eq 'Dedicated') {
            $bridgeJarFile = Join-Path (Join-Path (Split-Path -Parent $stablePath) `
                $SMB_RUNTIME_DEDICATED_BRIDGE_FOLDER) $SMB_RUNTIME_INSTRUMENT_JAR_NAME
            if (-not (Test-Path -LiteralPath $bridgeJarFile -PathType Leaf) -or
                    (Get-SMBRuntimeSha256 $bridgeJarFile) -ne
                        ([string]$value.instrumentJarSha256).ToUpperInvariant()) {
                return $null
            }
        }
        elseif ($bridgeReceipt) {
            $bridgeDllFile = Join-Path (Split-Path -Parent $stablePath) `
                $SMB_RUNTIME_INSTRUMENT_DLL_NAME
            $bridgeJarFile = Join-Path (Split-Path -Parent $stablePath) `
                $SMB_RUNTIME_INSTRUMENT_JAR_NAME
            if (-not (Test-Path -LiteralPath $bridgeDllFile -PathType Leaf) -or
                    -not (Test-Path -LiteralPath $bridgeJarFile -PathType Leaf) -or
                    (Get-SMBRuntimeSha256 $bridgeDllFile) -ne
                        ([string]$value.instrumentDllSha256).ToUpperInvariant() -or
                    (Get-SMBRuntimeSha256 $bridgeJarFile) -ne
                        ([string]$value.instrumentJarSha256).ToUpperInvariant()) {
                return $null
            }
        }
        if (-not [string]::IsNullOrWhiteSpace($ExpectedStableBootstrap) -and
                -not $stablePath.Equals((Get-SMBRuntimeFullPath $ExpectedStableBootstrap),
                    [StringComparison]::OrdinalIgnoreCase) -and
                @($expectedStables | Where-Object {
                    ([string]$_).Equals((Get-SMBRuntimeFullPath $ExpectedStableBootstrap),
                        [StringComparison]::OrdinalIgnoreCase)
                }).Count -eq 0) {
            return $null
        }
        if (-not [string]::IsNullOrWhiteSpace($ExpectedStableSha256) -and
                ([string]$value.stableBootstrapSha256).ToUpperInvariant() -ne
                    $ExpectedStableSha256.ToUpperInvariant()) {
            return $null
        }
        $coreRootValue = Get-SMBRuntimeFullPath ([string]$value.coreRoot)
        if (Test-Path -LiteralPath $coreRootValue -PathType Container) {
            Assert-SMBRuntimeSafeExistingChain $coreRootValue
        }
        elseif (-not $AllowMissingCoreRoot) {
            return $null
        }
        if (-not [string]::IsNullOrWhiteSpace($ExpectedCoreRoot) -and
                -not $coreRootValue.Equals((Get-SMBRuntimeFullPath $ExpectedCoreRoot),
                    [StringComparison]::OrdinalIgnoreCase)) {
            return $null
        }
        $coreUpdate = [bool]$AllowCoreUpdate -and $ExpectedReleaseSequence -ge 0 -and
            $ExpectedCoreSha256 -match '^[0-9A-Fa-f]{64}$' -and
            [long]$value.releaseSequence -lt $ExpectedReleaseSequence
        if (-not $coreUpdate) {
            if (-not [string]::IsNullOrWhiteSpace($ExpectedCoreSha256) -and
                    ([string]$value.coreJarSha256).ToUpperInvariant() -ne
                        $ExpectedCoreSha256.ToUpperInvariant()) {
                return $null
            }
            if ($ExpectedReleaseSequence -ge 0 -and
                    [long]$value.releaseSequence -ne $ExpectedReleaseSequence) {
                return $null
            }
        }
        $backup = Get-SMBRuntimeFullPath ([string]$value.baselineBackup)
        $allowed = Join-Path $StateRootValue ('backups\' + $ExpectedTarget.ToLowerInvariant())
        $allowedFull = Get-SMBRuntimeFullPath $allowed
        if (-not $backup.StartsWith($allowedFull + '\',
                    [StringComparison]::OrdinalIgnoreCase)) {
            return $null
        }
        if (Test-SMBRuntimePathOverlap -FirstPath $gameRootValue -SecondPath $StateRootValue) {
            return $null
        }
        if (-not (Test-Path -LiteralPath $backup -PathType Leaf) -or
                (Get-SMBRuntimeSha256 $backup) -ne
                    ([string]$value.baselineLauncherSha256).ToUpperInvariant()) {
            return $null
        }
        if ($hasCompanions -and -not (Test-SMBRuntimeReceiptCompanions `
                -Value $value.$SMB_RUNTIME_RECEIPT_COMPANION_FIELD `
                -GameRootValue $gameRootValue -AllowedBackupRoot $allowedFull)) {
            return $null
        }
        $coreJarValue = Join-Path $coreRootValue $SMB_RUNTIME_CORE_JAR_NAME
        $expectedCoreFileHash = if ($coreUpdate) {
            $ExpectedCoreSha256.ToUpperInvariant()
        } else {
            ([string]$value.coreJarSha256).ToUpperInvariant()
        }
        $coreJarPresent = Test-Path -LiteralPath $coreJarValue -PathType Leaf
        if (($coreJarPresent -or -not $AllowMissingCoreRoot) -and
                (-not $coreJarPresent -or
                    (Get-SMBRuntimeSha256 $coreJarValue) -ne $expectedCoreFileHash)) {
            return $null
        }
        if ((Get-SMBRuntimeSha256 $ExpectedLauncher) -ne
                ([string]$value.managedLauncherSha256).ToUpperInvariant()) {
            return $null
        }
        $value | Add-Member -NotePropertyName 'coreUpdate' -NotePropertyValue $coreUpdate
        return $value
    }
    catch {
        return $null
    }
}

function Get-SMBRuntimeReceiptGameRoot {
    param(
        [Parameter(Mandatory = $true)][string]$ReceiptPath,
        [Parameter(Mandatory = $true)][string]$ExpectedTarget,
        [Parameter(Mandatory = $true)][string[]]$LauncherNames,
        [Parameter(Mandatory = $true)][string]$StateRootValue,
        [switch]$AllowMissingCoreRoot
    )
    if (-not (Test-Path -LiteralPath $ReceiptPath -PathType Leaf)) {
        return $null
    }
    try {
        $bytes = [IO.File]::ReadAllBytes($ReceiptPath)
        if ($bytes.Length -lt 1 -or $bytes.Length -gt 32768) {
            return $null
        }
        $text = [Text.UTF8Encoding]::new($false, $true).GetString($bytes)
        $value = ConvertFrom-SMBRuntimeJson -Text $text
        $required = @('schema', 'target', 'gameRoot', 'launcher',
            'launcherFormat', 'baselineBackup', 'baselineLauncherSha256',
            'managedLauncherSha256', 'stableBootstrap',
            'stableBootstrapSha256', 'coreRoot', 'coreJarSha256',
            'releaseSequence', 'installedAt', 'lastAction')
        $actual = @($value.PSObject.Properties.Name | Sort-Object)
        if ($ExpectedTarget -eq 'Dedicated') {
            $actual = @($actual | Where-Object { $_ -ne $SMB_RUNTIME_RECEIPT_COMPANION_FIELD })
        }
        $bridgeFields = if ($ExpectedTarget -eq 'Dedicated') {
            $SMB_RUNTIME_RECEIPT_DEDICATED_BRIDGE_FIELDS
        } else { $SMB_RUNTIME_RECEIPT_BRIDGE_FIELDS }
        $withBridge = @($required + $bridgeFields | Sort-Object)
        $withMods3D = @($required + $SMB_RUNTIME_RECEIPT_MODS3D_FIELDS | Sort-Object)
        if ((($actual -join '|') -ne (($required | Sort-Object) -join '|') -and
                    ($actual -join '|') -ne ($withBridge -join '|') -and
                    -not ($ExpectedTarget -ne 'Dedicated' -and
                        ($actual -join '|') -eq ($withMods3D -join '|'))) -or
                [string]$value.schema -ne 'smb-runtime-target-receipt-v1' -or
                [string]$value.target -ne $ExpectedTarget) {
            return $null
        }
        $game = Get-SMBRuntimeFullPath ([string]$value.gameRoot)
        $launcher = Get-SMBRuntimeFullPath ([string]$value.launcher)
        $expected = $null
        foreach ($launcherNameValue in @($LauncherNames)) {
            $candidateLauncher = Get-SMBRuntimeFullPath (Join-Path $game $launcherNameValue)
            if ($launcher.Equals($candidateLauncher, [StringComparison]::OrdinalIgnoreCase)) {
                $expected = $candidateLauncher
            }
        }
        if ($null -eq $expected -or
                -not (Test-Path -LiteralPath $launcher -PathType Leaf)) {
            return $null
        }
        $strict = Get-SMBRuntimeReceipt -ReceiptPath $ReceiptPath `
            -ExpectedTarget $ExpectedTarget -ExpectedLauncher $expected `
            -StateRootValue $StateRootValue -AllowMissingCoreRoot:$AllowMissingCoreRoot
        if ($null -eq $strict) {
            return $null
        }
        Assert-SMBRuntimeSafeExistingChain $game
        return (Get-SMBRuntimeFullPath $game)
    }
    catch {
        return $null
    }
}

function Write-SMBRuntimeReport {
    param([Parameter(Mandatory = $true)][object]$Value)
    if ([string]::IsNullOrWhiteSpace($ReportPath)) {
        return
    }
    $targetPath = Get-SMBRuntimeFullPath $ReportPath
    $parent = Split-Path -Parent $targetPath
    if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
        throw "ReportPath parent must be created transactionally before report write: $parent"
    }
    Set-SMBRuntimeJsonAtomic -PathValue $targetPath -Value $Value
}

function Get-SMBRuntimeManagedState {
    param(
        [Parameter(Mandatory = $true)][string]$LauncherPath,
        [Parameter(Mandatory = $true)][string]$LauncherFormatValue,
        [Parameter(Mandatory = $true)][string]$DesiredAgent,
        [Parameter(Mandatory = $true)][string]$DesiredMode,
        [Parameter(Mandatory = $true)][string]$DesiredGame,
        [Parameter(Mandatory = $true)][string[]]$OwnedAgentPaths,
        [Parameter(Mandatory = $true)][string]$StableBootstrapPath,
        [Parameter(Mandatory = $true)][string]$StableConfigPath,
        [Parameter(Mandatory = $true)][string]$AcceptedStatePath,
        [Parameter(Mandatory = $true)][string]$InstallationsIndexPathValue,
        [Parameter(Mandatory = $true)][string]$ReceiptPathValue,
        [Parameter(Mandatory = $true)][string]$TargetValue,
        [Parameter(Mandatory = $true)][string]$StateRootValue,
        [Parameter(Mandatory = $true)][string]$GameRootValue,
        [Parameter(Mandatory = $true)][object]$BundleValue,
        [string]$BridgeDllPath = '',
        [string]$BridgeJarPath = '',
        [bool]$BridgeDesired = $false,
        [bool]$Mods3DDesired = $false,
        [string[]]$CompanionPaths = @()
    )
    $launcherTextValue = [IO.File]::ReadAllText($LauncherPath)
    $serverBridgeJarValue = if ($TargetValue -eq 'Dedicated') { $BridgeJarPath } else { '' }
    $launcherStateValue = Get-SMBRuntimeLauncherState -Text $launcherTextValue `
        -Format $LauncherFormatValue -DesiredAgent $DesiredAgent `
        -DesiredMode $DesiredMode -DesiredGame $DesiredGame `
        -OwnedAgentPaths $OwnedAgentPaths `
        -BridgeDllPath $BridgeDllPath -BridgeDesired $BridgeDesired `
        -BridgeJarPath $serverBridgeJarValue -Mods3DDesired $Mods3DDesired
    $launcherHashValue = Get-SMBRuntimeSha256 $LauncherPath
    $expectedCoreRoot = if ($null -ne $BundleValue.coreRoot) {
        [string]$BundleValue.coreRoot
    }
    else { '' }
    $stableHashValue = if (Test-Path -LiteralPath $StableBootstrapPath -PathType Leaf) {
        Get-SMBRuntimeSha256 $StableBootstrapPath
    }
    else { $null }
    $configStateValue = Get-SMBRuntimeBootstrapConfigState `
        -PathValue $StableConfigPath -ExpectedCoreRoot $expectedCoreRoot
    $expectedCoreHash = if ($null -ne $BundleValue.coreJarSha256) {
        ([string]$BundleValue.coreJarSha256).ToUpperInvariant()
    }
    else { '' }
    $expectedReleaseSequence = if ($null -ne $BundleValue.releaseSequence) {
        [long]$BundleValue.releaseSequence
    }
    else { [long]-1 }
    $acceptedValue = Get-SMBRuntimeAcceptedStateStatus `
        -PathValue $AcceptedStatePath `
        -ExpectedReleaseSequence $BundleValue.releaseSequence `
        -ExpectedCoreHash $expectedCoreHash
    $indexValue = Get-SMBRuntimeInstallationsIndex `
        -PathValue $InstallationsIndexPathValue
    $targetNameValue = $TargetValue.ToLowerInvariant()
    $entryExactValue = [bool]$indexValue.valid -and
        @($indexValue.entries | Where-Object {
            ([string]$_.target).ToLowerInvariant() -eq $targetNameValue -and
            ([string]$_.gameRoot).Equals($GameRootValue,
                [StringComparison]::OrdinalIgnoreCase) -and
            ([string]$_.launcher).Equals($LauncherPath,
                [StringComparison]::OrdinalIgnoreCase)
        }).Count -eq 1
    $receiptValue = Get-SMBRuntimeReceipt -ReceiptPath $ReceiptPathValue `
        -ExpectedTarget $TargetValue -ExpectedLauncher $LauncherPath `
        -StateRootValue $StateRootValue `
        -ExpectedStableBootstrap $StableBootstrapPath `
        -ExpectedStableSha256 ([string]$BundleValue.bootstrapSha256) `
        -ExpectedCoreRoot $expectedCoreRoot `
        -ExpectedCoreSha256 $expectedCoreHash `
        -ExpectedReleaseSequence $expectedReleaseSequence -AllowCoreUpdate
    $receiptManagedExactValue = $null -ne $receiptValue -and
        ([string]$receiptValue.managedLauncherSha256).ToUpperInvariant() -eq
            $launcherHashValue
    $receiptBundleExactValue = $false
    if ($null -ne $receiptValue -and $null -ne $BundleValue.releaseSequence -and
            [string]$BundleValue.coreJarSha256 -match '^[0-9A-Fa-f]{64}$') {
        try {
            $receiptBundleExactValue = [long]$receiptValue.releaseSequence -eq
                    [long]$BundleValue.releaseSequence -and
                ([string]$receiptValue.coreJarSha256).ToUpperInvariant() -eq
                    ([string]$BundleValue.coreJarSha256).ToUpperInvariant()
        }
        catch {
            $receiptBundleExactValue = $false
        }
    }
    $stableExactValue = [bool]$BundleValue.valid -and
        $stableHashValue -eq [string]$BundleValue.bootstrapSha256 -and
        [bool]$configStateValue.valid
    $foreignSmbAgentsValue = @(Get-SMBRuntimeForeignAgentArguments `
        -LauncherStateValue $launcherStateValue -OwnedAgentPaths $OwnedAgentPaths)
    $receiptCoreUpdateValue = $null -ne $receiptValue -and [bool]$receiptValue.coreUpdate
    $acceptedPendingValue = $receiptCoreUpdateValue -and [bool]$acceptedValue.wellFormed -and
        [long]$acceptedValue.releaseSequence -eq [long]$receiptValue.releaseSequence -and
        [string]$acceptedValue.coreJarSha256 -ceq
            ([string]$receiptValue.coreJarSha256).ToUpperInvariant()
    $bridgeStatusValue = if (-not [string]::IsNullOrWhiteSpace($BridgeJarPath)) {
        Get-SMBRuntimeInstrumentBridgeStatus -LauncherStateValue $launcherStateValue `
            -Desired $BridgeDesired -DllPath $BridgeDllPath -JarPath $BridgeJarPath `
            -Mods3D $Mods3DDesired
    }
    else { $null }
    $bridgeExactValue = $null -eq $bridgeStatusValue -or (
        [bool]$launcherStateValue.installedExact -and
        [bool]$bridgeStatusValue.filesExact -and
        (Test-SMBRuntimeReceiptBridgeMatches -ReceiptValue $receiptValue `
            -Desired $BridgeDesired -TargetValue $TargetValue `
            -Mods3DDesired $Mods3DDesired))
    $companionStatesValue = @(Get-SMBRuntimeCompanionStates `
        -CompanionPaths $CompanionPaths -LauncherFormatValue $LauncherFormatValue `
        -DesiredAgent $DesiredAgent -DesiredMode $DesiredMode -DesiredGame $DesiredGame `
        -OwnedAgentPaths $OwnedAgentPaths -BridgeJarPath $serverBridgeJarValue `
        -BridgeDesired $BridgeDesired -ReceiptValue $receiptValue)
    $companionsExactValue = @($companionStatesValue | Where-Object {
        -not ([bool]$_.state.installedExact -and [bool]$_.receiptManagedExact)
    }).Count -eq 0
    $companionFootprintValue = @($companionStatesValue | Where-Object {
        [bool]$_.footprint
    }).Count -gt 0
    $fullyInstalledValue = [bool]$launcherStateValue.installedExact -and
        $bridgeExactValue -and $companionsExactValue -and
        $stableExactValue -and $receiptManagedExactValue -and
        ($receiptBundleExactValue -or $receiptCoreUpdateValue) -and
        ([bool]$acceptedValue.exact -or $acceptedPendingValue) -and $entryExactValue -and
        @($foreignSmbAgentsValue).Count -eq 0
    $indexedFootprintValue = [bool]$indexValue.valid -and
        @($indexValue.entries | Where-Object {
            ([string]$_.target).ToLowerInvariant() -eq $targetNameValue
        }).Count -gt 0
    $targetFootprintValue = @($launcherStateValue.ownedAgents).Count -gt 0 -or
        @($launcherStateValue.bridgeAgents).Count -gt 0 -or
        @($launcherStateValue.ownedClasspathEntries).Count -gt 0 -or
        @($launcherStateValue.runtimeProperties).Count -gt 0 -or
        @($foreignSmbAgentsValue).Count -gt 0 -or $companionFootprintValue -or
        (Test-Path -LiteralPath $ReceiptPathValue) -or $indexedFootprintValue
    return [ordered]@{
        companionStates = $companionStatesValue
        companionsExact = $companionsExactValue
        launcherState = $launcherStateValue
        launcherHash = $launcherHashValue
        stableHash = $stableHashValue
        stableConfigState = $configStateValue
        stableExact = $stableExactValue
        acceptedState = $acceptedValue
        installationsIndex = $indexValue
        installationEntryExact = $entryExactValue
        foreignSmbAgentArguments = @($foreignSmbAgentsValue)
        receipt = $receiptValue
        fullyInstalled = $fullyInstalledValue
        targetFootprint = $targetFootprintValue
        bridgeStatus = $bridgeStatusValue
    }
}

function Update-SMBRuntimeResultManagedState {
    param(
        [Parameter(Mandatory = $true)][object]$ResultValue,
        [Parameter(Mandatory = $true)][hashtable]$Arguments
    )
    $state = Get-SMBRuntimeManagedState @Arguments
    $ResultValue.launcherAfterSha256 = [string]$state.launcherHash
    $ResultValue.launcherInstalledExact = [bool]$state.launcherState.installedExact
    $ResultValue.ownedAgentArguments = @($state.launcherState.ownedAgents)
    $ResultValue.ownedClasspathEntries = @($state.launcherState.ownedClasspathEntries)
    $ResultValue.otherJavaAgents = @($state.launcherState.otherAgents)
    $ResultValue.runtimeProperties = @($state.launcherState.runtimeProperties)
    $ResultValue.stableBootstrapSha256 = $state.stableHash
    $ResultValue.stableConfigValid = [bool]$state.stableConfigState.valid
    $ResultValue.stableConfigError = [string]$state.stableConfigState.error
    $ResultValue.stableExact = [bool]$state.stableExact
    $ResultValue.acceptedStateWellFormed = [bool]$state.acceptedState.wellFormed
    $ResultValue.acceptedExact = [bool]$state.acceptedState.exact
    $ResultValue.installationsIndexValid = [bool]$state.installationsIndex.valid
    $ResultValue.installationsIndexError = [string]$state.installationsIndex.error
    $ResultValue.installationEntryExact = [bool]$state.installationEntryExact
    $ResultValue.foreignSmbAgentArguments = @($state.foreignSmbAgentArguments)
    $ResultValue.stateRootFootprintConflict = @($state.foreignSmbAgentArguments).Count -gt 0
    $ResultValue.receiptValid = $null -ne $state.receipt
    $ResultValue.fullyInstalled = [bool]$state.fullyInstalled
    $ResultValue.companionLaunchers = @($state.companionStates | ForEach-Object {
        [ordered]@{
            launcher = [string]$_.launcher
            sha256 = [string]$_.sha256
            installedExact = [bool]$_.state.installedExact
            receiptManagedExact = [bool]$_.receiptManagedExact
        }
    })
    if ($null -ne $state.bridgeStatus) {
        foreach ($bridgeKey in @($state.bridgeStatus.Keys)) {
            $ResultValue.instrumentBridge[$bridgeKey] = $state.bridgeStatus[$bridgeKey]
        }
    }
    $ResultValue.installRequiresRepair = [bool]$state.targetFootprint -and
        -not [bool]$state.fullyInstalled
    $processSafe = [string]::IsNullOrWhiteSpace(
            [string]$ResultValue.processAuditError) -and
        @($ResultValue.runningGameProcessIds).Count -eq 0
    $installEligible = [bool]$ResultValue.supportedGame -and
        [bool]$ResultValue.sourceBundleValid -and $processSafe
    $ResultValue.canInstall = $installEligible -and
        -not [bool]$ResultValue.installRequiresRepair
    $ResultValue.canRepair = $installEligible
    $ResultValue.canUninstall = $processSafe
    return $state
}

$launcherNames = if ($Target -eq 'Client') {
    @('ProjectZomboid64.json')
} else {
    $SMB_RUNTIME_DEDICATED_LAUNCHER_NAMES
}
$launcherFormat = if ($Target -eq 'Client') { 'json' } else { 'batch' }
if ([string]::IsNullOrWhiteSpace($StateRoot)) {
    if ([string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
        throw 'LOCALAPPDATA is unavailable. Supply -StateRoot explicitly.'
    }
    $StateRoot = Join-Path $env:LOCALAPPDATA 'SIMBAproduz\SMB_Runtime'
}
$stateRootFull = Get-SMBRuntimeFullPath $StateRoot
Assert-SMBRuntimeSafeExistingChain $stateRootFull
if (Test-Path -LiteralPath $stateRootFull -PathType Leaf) {
    throw "StateRoot is a file, not a directory: $stateRootFull"
}
if ($stateRootFull -eq [IO.Path]::GetPathRoot($stateRootFull)) {
    throw 'StateRoot cannot be a drive root.'
}
$stateLock = Enter-SMBRuntimeStateLock -StateRootValue $stateRootFull `
    -CreateLockParent ($Action -in @('Install', 'Repair', 'Uninstall'))
try {
$windowsCodePage = Get-SMBRuntimeWindowsCodePage
$defaultStableRoot = Get-SMBRuntimeFullPath (Join-Path $stateRootFull 'bootstrap')
$asciiBootstrapContainer = Get-SMBRuntimeAsciiBootstrapContainer -StateRootValue $stateRootFull
$asciiStableRoot = if ([string]::IsNullOrWhiteSpace($asciiBootstrapContainer)) { '' } else {
    Get-SMBRuntimeFullPath (Join-Path $asciiBootstrapContainer 'bootstrap')
}
$stableRootRelocated = -not (Test-SMBRuntimeLauncherReadablePath -PathValue $defaultStableRoot `
        -CodePage $windowsCodePage) -and
    -not [string]::IsNullOrWhiteSpace($asciiStableRoot) -and
    (Test-SMBRuntimeLauncherReadablePath -PathValue $asciiStableRoot -CodePage $windowsCodePage)
$stableRoot = if ($stableRootRelocated) { $asciiStableRoot } else { $defaultStableRoot }
$alternateStableRoots = @(@($defaultStableRoot, $asciiStableRoot) | Where-Object {
    -not [string]::IsNullOrWhiteSpace([string]$_) -and
        -not ([string]$_).Equals($stableRoot, [StringComparison]::OrdinalIgnoreCase)
})
if ($stableRootRelocated) {
    Assert-SMBRuntimeAsciiBootstrapContainer $asciiBootstrapContainer
}
$script:SMBRuntimeAlternateBridgeDllPaths = @($alternateStableRoots | ForEach-Object {
    Get-SMBRuntimeFullPath (Join-Path $_ $SMB_RUNTIME_INSTRUMENT_DLL_NAME)
})
$script:SMBRuntimeAlternateServerBridgeJarPaths = @($alternateStableRoots | ForEach-Object {
    Get-SMBRuntimeFullPath (Join-Path (Join-Path $_ $SMB_RUNTIME_DEDICATED_BRIDGE_FOLDER) `
        $SMB_RUNTIME_INSTRUMENT_JAR_NAME)
})
$stableBootstrap = Join-Path $stableRoot 'SMB_Runtime-bootstrap.jar'
$stableConfig = Join-Path $stableRoot 'bootstrap-config.json'
$acceptedState = Join-Path $stableRoot 'accepted-core.state'
$installationsIndexPath = Join-Path $stateRootFull 'installations.json'
$receiptRoot = Join-Path $stateRootFull 'receipts'
$receiptPath = Join-Path $receiptRoot ($Target.ToLowerInvariant() + '.json')
$backupRoot = Join-Path $stateRootFull ('backups\' + $Target.ToLowerInvariant())

$gameRootCandidate = $GameRoot
if ([string]::IsNullOrWhiteSpace($gameRootCandidate)) {
    $gameRootCandidate = Get-SMBRuntimeReceiptGameRoot -ReceiptPath $receiptPath `
        -ExpectedTarget $Target -LauncherNames $launcherNames `
        -StateRootValue $stateRootFull -AllowMissingCoreRoot:($Action -eq 'Uninstall')
}
$gameRootFull = Resolve-SMBRuntimeGameRoot -ExplicitRoot $gameRootCandidate `
    -TargetValue $Target
$dedicatedLayout = if ($Target -eq 'Dedicated') {
    Get-SMBRuntimeDedicatedLayout $gameRootFull
} else { $null }
$launcherName = if ($Target -eq 'Client') {
    'ProjectZomboid64.json'
} else { [string]$dedicatedLayout.launcherName }
$gameJarRelative = if ($Target -eq 'Client') {
    'projectzomboid.jar'
} else { [string]$dedicatedLayout.gameJarRelative }
$rewriteLibraryPath = $Target -eq 'Client' -or [bool]$dedicatedLayout.rewriteLibraryPath
$launcherLayoutValue = if ($Target -eq 'Client') { 'client-json' } else { [string]$dedicatedLayout.layout }
$launcher = Get-SMBRuntimeFullPath (Join-Path $gameRootFull $launcherName)
$gameJar = Get-SMBRuntimeFullPath (Join-Path $gameRootFull $gameJarRelative)
$companionLaunchers = @(if ($Target -eq 'Dedicated') {
    foreach ($companionName in @($dedicatedLayout.companionNames)) {
        Get-SMBRuntimeFullPath (Join-Path $gameRootFull $companionName)
    }
})

$runtimeRootFull = $null
$runtimeRootError = ''
try {
    $runtimeRootFull = Resolve-SMBRuntimeRoot -ExplicitRoot $RuntimeRoot
}
catch {
    if ($Action -ne 'Status' -and $Action -ne 'Uninstall') {
        throw
    }
    $runtimeRootError = $_.Exception.Message
}

$ownedAgentPaths = @($stableBootstrap) + @($alternateStableRoots | ForEach-Object {
    Get-SMBRuntimeFullPath (Join-Path $_ 'SMB_Runtime-bootstrap.jar')
})
if ($null -ne $runtimeRootFull) {
    $ownedAgentPaths += Get-SMBRuntimeFullPath (Join-Path $runtimeRootFull `
        $SMB_RUNTIME_BOOTSTRAP_RELATIVE)
    $ownedAgentPaths += Get-SMBRuntimeFullPath (Join-Path $runtimeRootFull `
        '42\media\java\client\SMB_Runtime-agent.jar')
}

$targetCommandOption = if ($Target -eq 'Dedicated') { ' -Target Dedicated' } else { '' }
if ($null -ne $runtimeRootFull -and
        (Test-SMBRuntimePathOverlap -FirstPath $gameRootFull -SecondPath $runtimeRootFull)) {
    if (-not $runtimeRootFull.StartsWith($gameRootFull + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw ('The folder given to -GameRoot (' + $gameRootFull + ') is inside the SMB Runtime mod folder (' +
            $runtimeRootFull + '). What to do: give -GameRoot the Project Zomboid game or server folder. ' +
            'Nothing was changed.')
    }
    $itemMatch = [regex]::Match($runtimeRootFull,
        '(?i)\\workshop\\content\\' + $SMB_RUNTIME_GAME_APP_ID + '\\(?<item>[0-9]+)\\mods\\[^\\]+$')
    $itemName = if ($itemMatch.Success) { $itemMatch.Groups['item'].Value } else { '3771291698' }
    $libraryInstaller = ''
    $gameParent = Split-Path -Parent $gameRootFull
    if (-not [string]::IsNullOrWhiteSpace($gameParent) -and
            (Split-Path -Leaf $gameParent).Equals('common', [StringComparison]::OrdinalIgnoreCase)) {
        $candidateInstaller = Join-Path (Split-Path -Parent $gameParent) ('workshop\content\' +
            $SMB_RUNTIME_GAME_APP_ID + '\' + $itemName + '\mods\SMB_Runtime\Tools\Windows\UNINSTALL.cmd')
        if ((Test-Path -LiteralPath $candidateInstaller -PathType Leaf) -and
                -not (Test-SMBRuntimePathOverlap -FirstPath $gameRootFull -SecondPath $candidateInstaller)) {
            $libraryInstaller = Get-SMBRuntimeFullPath $candidateInstaller
        }
    }
    $whatToDo = if (-not [string]::IsNullOrWhiteSpace($libraryInstaller)) {
        $libraryCommand = '"' + $libraryInstaller + '"' + $targetCommandOption + ' -GameRoot "' +
            $gameRootFull + '"'
        Write-SMBRuntimeCommandLine -Label 'Command to run:' -Command $libraryCommand
        'What to do: run this command, which uses the copy Steam downloaded for the game: ' +
            $libraryCommand + '.'
    }
    else {
        'What to do: run UNINSTALL.cmd' + $targetCommandOption + ' -GameRoot "' + $gameRootFull +
            '" from Tools\Windows inside the SMB Runtime copy that Steam downloaded for the game, in your ' +
            'Steam library: ...\steamapps\workshop\content\' + $SMB_RUNTIME_GAME_APP_ID + '\' + $itemName +
            '\mods\SMB_Runtime\Tools\Windows. If there is no such copy on this computer, copy the whole ' +
            'SMB_Runtime mod folder (' + $runtimeRootFull + ') to a folder outside ' + $gameRootFull +
            ' and run Tools\Windows\UNINSTALL.cmd' + $targetCommandOption + ' -GameRoot "' + $gameRootFull +
            '" from that copy.'
    }
    throw ('This UNINSTALL.cmd is inside the game or server folder it would change: the SMB Runtime copy in ' +
        $runtimeRootFull + ' is inside ' + $gameRootFull + '. The removal must run from a copy outside that folder. ' +
        $whatToDo + ' Nothing was changed.')
}
if (Test-SMBRuntimePathOverlap -FirstPath $stateRootFull -SecondPath $gameRootFull) {
    throw ('StateRoot must remain outside the game and Workshop mod roots. The SMB Runtime state folder (' +
        $stateRootFull + ') and the game folder (' + $gameRootFull + ') are inside one another. ' +
        'What to do: run UNINSTALL.cmd' + $targetCommandOption + ' without -StateRoot, or give -StateRoot a ' +
        'folder outside the game folder. Nothing was changed.')
}
if ($stableRootRelocated -and
        ((Test-SMBRuntimePathOverlap -FirstPath $asciiBootstrapContainer -SecondPath $gameRootFull) -or
            ($null -ne $runtimeRootFull -and
                (Test-SMBRuntimePathOverlap -FirstPath $asciiBootstrapContainer -SecondPath $runtimeRootFull)))) {
    throw ('The SMB Runtime startup folder (' + $asciiBootstrapContainer + ') would be inside the game ' +
        'or the SMB Runtime mod folder. Nothing was changed.')
}
if ($null -ne $runtimeRootFull -and
        (Test-SMBRuntimePathOverlap -FirstPath $stateRootFull -SecondPath $runtimeRootFull)) {
    throw ('StateRoot must remain outside the game and Workshop mod roots. The SMB Runtime state folder (' +
        $stateRootFull + ') and the SMB Runtime mod folder (' + $runtimeRootFull + ') are inside one ' +
        'another. What to do: run UNINSTALL.cmd' + $targetCommandOption + ' without -StateRoot, or give ' +
        '-StateRoot a folder outside the SMB Runtime mod folder. Nothing was changed.')
}

$protectedReportPaths = @(
    $gameRootFull,
    $stateRootFull,
    $stableRoot,
    $stableBootstrap,
    $stableConfig,
    $acceptedState,
    $installationsIndexPath,
    $receiptRoot,
    $receiptPath,
    $backupRoot
)
if ($null -ne $runtimeRootFull) {
    $protectedReportPaths += $runtimeRootFull
}
$reportPathFull = Assert-SMBRuntimeReportPathSafe -Candidate $ReportPath `
    -ProtectedPaths $protectedReportPaths
$ReportPath = if ($null -ne $reportPathFull) { $reportPathFull } else { '' }
$reportParentPath = if ([string]::IsNullOrWhiteSpace($ReportPath)) {
    ''
} else {
    Split-Path -Parent $ReportPath
}
$reportParentDirectories = if ([string]::IsNullOrWhiteSpace($reportParentPath)) {
    @()
} else {
    @(Get-SMBRuntimeMissingDirectoryChain $reportParentPath)
}

$agentArgument = if ($Target -eq 'Client') {
    '-Djava.system.class.loader=' + $SMB_RUNTIME_APPLICATION_CLASS_LOADER
} else {
    '-javaagent:"' + $stableBootstrap + '"'
}
$modeArgument = '-Dsmb.runtime.mode=' +
    $(if ($Target -eq 'Client') { 'auto' } else { 'server' })
$gameArgument = if ($launcherFormat -eq 'json') {
    '-Dsmb.runtime.gameJar=' + $gameJar
}
else {
    '-Dsmb.runtime.gameJar="' + $gameJar + '"'
}

$bridgeFolder = if ($Target -eq 'Client') { $stableRoot } else {
    Join-Path $stableRoot $SMB_RUNTIME_DEDICATED_BRIDGE_FOLDER
}
$stableBridgeDll = if ($Target -eq 'Client') {
    Get-SMBRuntimeFullPath (Join-Path $stableRoot $SMB_RUNTIME_INSTRUMENT_DLL_NAME)
} else { '' }
$stableBridgeJar = Get-SMBRuntimeFullPath (Join-Path $bridgeFolder $SMB_RUNTIME_INSTRUMENT_JAR_NAME)
$bridgeApplies = $true
$bridgeReceiptClaim = Get-SMBRuntimeReceiptBridgeClaim -ReceiptPathValue $receiptPath
$mods3DRequested = $Mods3D
if ($Target -eq 'Client' -and $Mods3D -eq 'Keep' -and $InstrumentBridge -ne 'Keep') {
    $mods3DRequested = $InstrumentBridge
}
$mods3DReceiptClaim = $Target -eq 'Client' -and
    (Get-SMBRuntimeReceiptMods3DClaim -ReceiptPathValue $receiptPath)
$bridgeDesired = $bridgeApplies -and $Action -ne 'Uninstall' -and $(
    if ($Target -eq 'Client') { $true } else {
        switch ($InstrumentBridge) {
            'On' { $true }
            'Off' { $false }
            default { $bridgeReceiptClaim }
        }
    })
$mods3DDesired = $Target -eq 'Client' -and $Action -ne 'Uninstall' -and $(
    switch ($mods3DRequested) {
        'On' { $true }
        'Off' { $false }
        default { $mods3DReceiptClaim }
    })
$bridgeDllForState = $stableBridgeDll
$bridgeJarForState = $stableBridgeJar
$serverBridgeJarForState = if ($Target -eq 'Dedicated') { $stableBridgeJar } else { '' }
$bridgeFiles = @(@($stableBridgeDll, $stableBridgeJar) | Where-Object {
    -not [string]::IsNullOrWhiteSpace($_)
})

$launcherBeforeBytes = [IO.File]::ReadAllBytes($launcher)
$launcherBeforeHash = Get-SMBRuntimeSha256 $launcher
$launcherText = [IO.File]::ReadAllText($launcher)
$unreadableLauncherSaved = $null
if ($Action -eq 'Uninstall' -and $launcherFormat -eq 'json' -and
        -not (Test-SMBRuntimeLauncherJsonReadable -Text $launcherText)) {
    $unreadableLauncherSaved = Restore-SMBRuntimeUnreadableLauncher -LauncherPath $launcher `
        -ReceiptPathValue $receiptPath -BackupRootValue $backupRoot -LauncherBytes $launcherBeforeBytes
    $launcherBeforeBytes = [IO.File]::ReadAllBytes($launcher)
    $launcherBeforeHash = Get-SMBRuntimeSha256 $launcher
    $launcherText = [IO.File]::ReadAllText($launcher)
}
$launcherState = Get-SMBRuntimeLauncherState -Text $launcherText -Format $launcherFormat `
    -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
    -OwnedAgentPaths $ownedAgentPaths `
    -BridgeDllPath $bridgeDllForState -BridgeDesired $bridgeDesired `
    -BridgeJarPath $serverBridgeJarForState -Mods3DDesired $mods3DDesired
$cleanLauncherText = Get-SMBRuntimeLauncherText -State $launcherState `
    -OriginalText $launcherText -Format $launcherFormat -InstallEnabled $false `
    -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
    -OwnedAgentPaths $ownedAgentPaths `
    -BridgeDllPath $bridgeDllForState -BridgeDesired $false `
    -DropBridgeWmi ($Target -eq 'Client' -and $mods3DReceiptClaim) `
    -BridgeJarPath $serverBridgeJarForState
$gameJarAvailable = Test-Path -LiteralPath $gameJar -PathType Leaf
$gameHash = if ($gameJarAvailable) { Get-SMBRuntimeSha256 $gameJar } else { $null }
$steamLaunchScan = Get-SMBRuntimeSteamLaunchOptionsScan -ExplicitRoots $SteamRoot
$keepCompanionAhead = if ($Target -eq 'Client' -and $bridgeDesired) {
    Get-SMBRuntimeCertifiedCompanionArgument -State $launcherState -GameJar $gameJar -GameHash $gameHash `
        -SteamLaunchScan $steamLaunchScan
} else { '' }
$installLauncherText = Get-SMBRuntimeLauncherText -State $launcherState `
    -OriginalText $launcherText -Format $launcherFormat -InstallEnabled $true `
    -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
    -OwnedAgentPaths $ownedAgentPaths `
    -BridgeDllPath $bridgeDllForState -BridgeDesired $bridgeDesired `
    -DropBridgeWmi ($Target -eq 'Client' -and $mods3DReceiptClaim -and -not $mods3DDesired) `
    -BridgeJarPath $serverBridgeJarForState -Mods3DDesired $mods3DDesired `
    -RewriteLibraryPath $rewriteLibraryPath -KeepCompanionAhead $keepCompanionAhead
$companionInitial = @(Get-SMBRuntimeCompanionStates -CompanionPaths $companionLaunchers `
    -LauncherFormatValue $launcherFormat -DesiredAgent $agentArgument `
    -DesiredMode $modeArgument -DesiredGame $gameArgument `
    -OwnedAgentPaths $ownedAgentPaths -BridgeJarPath $serverBridgeJarForState `
    -BridgeDesired $bridgeDesired -ReceiptValue $null)
foreach ($companion in $companionInitial) {
    $companion['cleanText'] = Get-SMBRuntimeLauncherText -State $companion.state `
        -OriginalText ([string]$companion.text) -Format $launcherFormat -InstallEnabled $false `
        -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
        -OwnedAgentPaths $ownedAgentPaths -BridgeDllPath '' -BridgeDesired $false `
        -BridgeJarPath $serverBridgeJarForState
    $companion['installText'] = Get-SMBRuntimeLauncherText -State $companion.state `
        -OriginalText ([string]$companion.text) -Format $launcherFormat -InstallEnabled $true `
        -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
        -OwnedAgentPaths $ownedAgentPaths -BridgeDllPath '' -BridgeDesired $bridgeDesired `
        -BridgeJarPath $serverBridgeJarForState -RewriteLibraryPath $rewriteLibraryPath
}

$bundle = if ($null -ne $runtimeRootFull) {
    Test-SMBRuntimeReleaseBundle -RuntimeRootValue $runtimeRootFull
}
else {
    [ordered]@{
        valid = $false
        errors = @('runtime_root_unavailable:' + $runtimeRootError)
        modInfo = $null
        packageVersion = $null
        bootstrap = $null
        bootstrapSidecar = $null
        bootstrapSha256 = $null
        coreRoot = $null
        coreJar = $null
        coreJarSha256 = $null
        coreManifest = $null
        coreSignature = $null
        coreManifestV2 = $null
        coreSignatureV2 = $null
        gameProfiles = @()
        uncertifiedGamePolicy = $null
        releaseSequence = $null
        coreVersion = $null
    }
}
$gameSelection = Get-SMBRuntimeGameSelection -GameHash $gameHash -BundleValue $bundle
$supportedGame = $gameJarAvailable -and [bool]$bundle.valid -and
    @('certified', 'structural') -contains [string]$gameSelection.status
$bridgeSource = if ($bridgeDesired) {
    Test-SMBRuntimeInstrumentBridgeSource -RuntimeRootValue ([string]$runtimeRootFull)
} else { $null }
$bridgeRefusal = ''
if ($Action -ne 'Uninstall') {
    $zombieBuddyGuard = if ($Target -eq 'Client') { $mods3DDesired } else { $bridgeDesired }
    if ($zombieBuddyGuard -and [bool]$launcherState.zombieBuddy) {
        $bridgeRefusal = 'zombiebuddy_present'
    }
    elseif ($bridgeDesired -and -not [bool]$bridgeSource.valid) {
        $bridgeRefusal = 'bridge_source_invalid'
    }
}
$codePagePathsOutside = @()
if ($Target -eq 'Client' -and $Action -ne 'Uninstall') {
    $jvmOptionPaths = @($stableBootstrap, $gameJar)
    if ($bridgeDesired) {
        $jvmOptionPaths += $stableBridgeDll
    }
    $codePagePathsOutside = @($jvmOptionPaths | Where-Object {
        -not (Test-SMBRuntimeLauncherReadablePath -PathValue $_ -CodePage $windowsCodePage)
    })
}
$pathRefusal = if ($codePagePathsOutside.Count -gt 0) {
    'path_outside_windows_codepage'
} else { '' }
$processAudit = Get-SMBRuntimeActiveProcessAudit
$expectedReceiptReleaseSequence = if ($null -ne $bundle.releaseSequence) {
    [long]$bundle.releaseSequence
}
else { [long]-1 }
$receipt = Get-SMBRuntimeReceipt -ReceiptPath $receiptPath -ExpectedTarget $Target `
    -ExpectedLauncher $launcher -StateRootValue $stateRootFull `
    -ExpectedStableBootstrap $stableBootstrap `
    -ExpectedStableSha256 ([string]$bundle.bootstrapSha256) `
    -ExpectedCoreRoot ([string]$bundle.coreRoot) `
    -ExpectedCoreSha256 ([string]$bundle.coreJarSha256) `
    -ExpectedReleaseSequence $expectedReceiptReleaseSequence -AllowCoreUpdate `
    -AllowMissingCoreRoot:($Action -eq 'Uninstall')
$companionReceiptSource = if ($null -ne $receipt) { $receipt } elseif ($companionInitial.Count -gt 0) {
    Get-SMBRuntimeReceiptCompanionSource -ReceiptPathValue $receiptPath `
        -GameRootValue $gameRootFull -AllowedBackupRoot (Get-SMBRuntimeFullPath $backupRoot)
} else { $null }
foreach ($companion in $companionInitial) {
    $companionEntry = Get-SMBRuntimeReceiptCompanionEntry -ReceiptValue $companionReceiptSource `
        -LauncherPath ([string]$companion.launcher)
    $companion['receiptEntry'] = $companionEntry
    $companion['receiptManagedExact'] = $null -ne $companionEntry -and
        ([string]$companionEntry.managedLauncherSha256).ToUpperInvariant() -eq
            [string]$companion.sha256
}
$companionFootprint = @($companionInitial | Where-Object { [bool]$_.footprint }).Count -gt 0
$companionsExactCore = @($companionInitial | Where-Object {
    -not ([bool]$_.state.installedExactCore -and [bool]$_.receiptManagedExact)
}).Count -eq 0
$companionsExact = @($companionInitial | Where-Object {
    -not ([bool]$_.state.installedExact -and [bool]$_.receiptManagedExact)
}).Count -eq 0
$stableAvailable = Test-Path -LiteralPath $stableBootstrap -PathType Leaf
$stableHash = if ($stableAvailable) { Get-SMBRuntimeSha256 $stableBootstrap } else { $null }
$stableConfigState = Get-SMBRuntimeBootstrapConfigState -PathValue $stableConfig `
    -ExpectedCoreRoot $(if ($null -ne $bundle.coreRoot) {
        [string]$bundle.coreRoot
    } else { '' })
$stableExact = [bool]$bundle.valid -and
    $stableHash -eq [string]$bundle.bootstrapSha256 -and
    [bool]$stableConfigState.valid
$acceptedStatus = Get-SMBRuntimeAcceptedStateStatus -PathValue $acceptedState `
    -ExpectedReleaseSequence $bundle.releaseSequence `
    -ExpectedCoreHash $(if ($null -ne $bundle.coreJarSha256) {
        ([string]$bundle.coreJarSha256).ToUpperInvariant()
    } else { '' })
$installationsIndex = Get-SMBRuntimeInstallationsIndex -PathValue $installationsIndexPath
$targetName = $Target.ToLowerInvariant()
$foreignSmbAgents = @(Get-SMBRuntimeForeignAgentArguments `
    -LauncherStateValue $launcherState -OwnedAgentPaths $ownedAgentPaths)
$targetRootConflict = Get-SMBRuntimeTargetRootConflict `
    -TargetValue $Target -CurrentGameRoot $gameRootFull -CurrentLauncher $launcher `
    -InstallationsIndexValue $installationsIndex -ReceiptPathValue $receiptPath `
    -StrictReceipt $receipt
$releasedBaseline = if ($null -eq $receipt -and
        @($targetRootConflict.releasedGameRoots).Count -gt 0) {
    Get-SMBRuntimeReleasedReceiptBaseline -ReceiptPathValue $receiptPath `
        -ExpectedTarget $Target -BackupRootValue $backupRoot `
        -LauncherSha256 $launcherBeforeHash
} else { $null }
$currentInstallationEntryExact = [bool]$installationsIndex.valid -and
    @($installationsIndex.entries | Where-Object {
        ([string]$_.target).ToLowerInvariant() -eq $targetName -and
        ([string]$_.gameRoot).Equals($gameRootFull,
            [StringComparison]::OrdinalIgnoreCase) -and
        ([string]$_.launcher).Equals($launcher,
            [StringComparison]::OrdinalIgnoreCase)
    }).Count -eq 1
$warnings = [Collections.Generic.List[string]]::new()
if (-not [string]::IsNullOrWhiteSpace($runtimeRootError)) {
    $warnings.Add($runtimeRootError)
}
if ([bool]$stableConfigState.exists -and -not [bool]$stableConfigState.valid) {
    $warnings.Add('bootstrap-config.json is invalid: ' +
        [string]$stableConfigState.error)
}
if ([bool]$acceptedStatus.exists -and -not [bool]$acceptedStatus.wellFormed) {
    $warnings.Add('accepted-core.state is malformed: ' +
        [string]$acceptedStatus.error)
}
if ([bool]$installationsIndex.exists -and -not [bool]$installationsIndex.valid) {
    $warnings.Add('installations.json is invalid: ' +
        [string]$installationsIndex.error)
}
if (@($launcherState.otherAgents).Count -gt 0) {
    $warnings.Add('External javaagents are present. Their order and values will be preserved.')
}
if (@($launcherState.otherNativeAgents).Count -gt 0) {
    $warnings.Add('External native agents (-agentpath/-agentlib) are present. Their order and values will be preserved.')
}
if ([bool]$steamLaunchScan.zombieBuddy -and $mods3DDesired -and $Target -eq 'Client') {
    $warnings.Add('Steam launch options for Project Zomboid mention zbNative (ZombieBuddy). They are read-only for this installer.')
}
foreach ($scanError in @($steamLaunchScan.errors)) {
    $warnings.Add('Steam launch options scan: ' + $scanError)
}
if ([string]$gameSelection.status -eq 'structural') {
    $warnings.Add('This Project Zomboid build is not certified for this SMB Runtime release. The signed policy allows structural mode: the core checks the game symbols at every boot and keeps class-transform modules disabled.')
}
if (@($launcherState.ownedAgents).Count -gt 0 -and -not [bool]$launcherState.installedExact) {
    $warnings.Add('A legacy or noncanonical SMB Runtime agent reference will be migrated.')
}
if ($null -eq $receipt -and [bool]$launcherState.installedExact) {
    $warnings.Add('The launcher is configured but the target receipt is missing.')
}
if ((Test-Path -LiteralPath $receiptPath) -and $null -eq $receipt -and
        @($targetRootConflict.releasedGameRoots).Count -eq 0) {
    $warnings.Add('The target receipt exists but is invalid. Run UNINSTALL.cmd with an explicit -GameRoot.')
}
foreach ($releasedRoot in @($targetRootConflict.releasedGameRoots)) {
    $warnings.Add('SMB Runtime was registered for ' + $releasedRoot +
        ', which no longer has the game launcher (the game was moved or removed). ' +
        'That registration is released and this folder takes its place.')
}

$result = [ordered]@{
    schema = 'smb-runtime-setup-v6-draft'
    timestamp = [DateTimeOffset]::Now.ToString('o')
    action = $Action
    target = $Target
    writesPerformed = $false
    runtimeRoot = $runtimeRootFull
    gameRoot = $gameRootFull
    gameJar = $gameJar
    gameJarSha256 = $gameHash
    gameProfile = [string]$gameSelection.status
    gameBuild = $gameSelection.gameBuild
    certifiedGameBuilds = @($bundle.gameProfiles | ForEach-Object {
        [string]$_.gameBuild
    })
    uncertifiedGamePolicy = $bundle.uncertifiedGamePolicy
    supportedGame = $supportedGame
    launcher = $launcher
    launcherFormat = $launcherFormat
    launcherLayout = $launcherLayoutValue
    companionLaunchers = @($companionInitial | ForEach-Object {
        [ordered]@{
            launcher = [string]$_.launcher
            sha256 = [string]$_.sha256
            installedExact = [bool]$_.state.installedExact
            receiptManagedExact = [bool]$_.receiptManagedExact
        }
    })
    launcherBeforeSha256 = $launcherBeforeHash
    launcherAfterSha256 = $launcherBeforeHash
    launcherInstalledExact = [bool]$launcherState.installedExact
    ownedAgentArguments = @($launcherState.ownedAgents)
    ownedClasspathEntries = @($launcherState.ownedClasspathEntries)
    otherJavaAgents = @($launcherState.otherAgents)
    runtimeProperties = @($launcherState.runtimeProperties)
    stateRoot = $stateRootFull
    stableBootstrap = $stableBootstrap
    stableBootstrapSha256 = $stableHash
    stableConfig = $stableConfig
    stableConfigValid = [bool]$stableConfigState.valid
    stableConfigError = [string]$stableConfigState.error
    stableExact = $stableExact
    acceptedState = $acceptedState
    acceptedStateWellFormed = [bool]$acceptedStatus.wellFormed
    acceptedExact = [bool]$acceptedStatus.exact
    installationsIndex = $installationsIndexPath
    installationsIndexValid = [bool]$installationsIndex.valid
    installationsIndexError = [string]$installationsIndex.error
    installationEntryExact = $currentInstallationEntryExact
    targetRootConflict = [bool]$targetRootConflict.conflict
    targetRootConflictReasons = @($targetRootConflict.reasons)
    claimedTargetGameRoots = @($targetRootConflict.claimedGameRoots)
    releasedTargetGameRoots = @($targetRootConflict.releasedGameRoots)
    releasedBaselineReused = $false
    foreignSmbAgentArguments = @($foreignSmbAgents)
    stateRootFootprintConflict = @($foreignSmbAgents).Count -gt 0
    bootstrapPreflightExecuted = $false
    bootstrapPreflightPassed = $null
    bootstrapPreflightExitCode = $null
    bootstrapPreflightGameProfile = ''
    bootstrapPreflightGameBuild = ''
    bootstrapPreflightOutput = ''
    coreRoot = $bundle.coreRoot
    sourceBundleValid = [bool]$bundle.valid
    sourceBundleErrors = @($bundle.errors)
    packageVersion = $bundle.packageVersion
    sourceBootstrapSha256 = $bundle.bootstrapSha256
    coreJarSha256 = $bundle.coreJarSha256
    coreVersion = $bundle.coreVersion
    releaseSequence = $bundle.releaseSequence
    receipt = $receiptPath
    receiptValid = $null -ne $receipt
    reportParentDirectories = @($reportParentDirectories)
    reportParentDirectoriesCreated = @()
    runningGameProcessIds = @($processAudit.processIds)
    processAuditError = $processAudit.error
    commitProcessAuditExecuted = $false
    commitRunningGameProcessIds = @()
    commitProcessAuditError = ''
    warnings = @($warnings)
    canInstall = $supportedGame -and [bool]$bundle.valid -and
        [string]::IsNullOrWhiteSpace([string]$processAudit.error) -and
        @($processAudit.processIds).Count -eq 0 -and
        -not [bool]$targetRootConflict.conflict -and
        @($foreignSmbAgents).Count -eq 0 -and
        [string]::IsNullOrEmpty($bridgeRefusal) -and
        [string]::IsNullOrEmpty($pathRefusal)
    canRepair = $supportedGame -and [bool]$bundle.valid -and
        [string]::IsNullOrWhiteSpace([string]$processAudit.error) -and
        @($processAudit.processIds).Count -eq 0 -and
        -not [bool]$targetRootConflict.conflict -and
        @($foreignSmbAgents).Count -eq 0 -and
        [string]::IsNullOrEmpty($bridgeRefusal) -and
        [string]::IsNullOrEmpty($pathRefusal)
    canUninstall = [string]::IsNullOrWhiteSpace([string]$processAudit.error) -and
        @($processAudit.processIds).Count -eq 0
    fullyInstalled = $false
    installRequiresRepair = $false
    exactBaselineRestored = $false
    surgicalRemoval = $false
    rollbackPerformed = $false
    rollbackSucceeded = $null
    rollbackErrors = @()
    sharedBootstrapRemoved = $false
    transactionBackup = $null
    instrumentBridge = $null
}
$bridgeInitial = Get-SMBRuntimeInstrumentBridgeStatus -LauncherStateValue $launcherState `
    -Desired $bridgeDesired -DllPath $stableBridgeDll -JarPath $stableBridgeJar `
    -Mods3D $mods3DDesired
$bridgeInitial['requested'] = $InstrumentBridge
$bridgeInitial['mods3DRequested'] = $Mods3D
$bridgeInitial['sourceValid'] = if ($null -ne $bridgeSource) { [bool]$bridgeSource.valid } else { $null }
$bridgeInitial['sourceErrors'] = if ($null -ne $bridgeSource) { @($bridgeSource.errors) } else { @() }
$bridgeInitial['steamLaunchOptionsZombieBuddy'] = [bool]$steamLaunchScan.zombieBuddy
$bridgeInitial['steamLaunchOptionsFiles'] = @($steamLaunchScan.files)
$bridgeInitial['steamLaunchOptionsErrors'] = @($steamLaunchScan.errors)
$bridgeInitial['refusal'] = $bridgeRefusal
$result.instrumentBridge = $bridgeInitial
$result['windowsCodePage'] = [ordered]@{
    codePage = $windowsCodePage
    pathsOutside = @($codePagePathsOutside)
    refusal = $pathRefusal
    refusalMessage = ''
}
$result['unreadableLauncherSaved'] = $unreadableLauncherSaved
$result['bootstrapFolder'] = [ordered]@{
    path = $stableRoot
    relocated = [bool]$stableRootRelocated
    defaultPath = $defaultStableRoot
}

$indexedTargetFootprint = [bool]$installationsIndex.valid -and
    @($installationsIndex.entries | Where-Object {
        ([string]$_.target).ToLowerInvariant() -eq $targetName
    }).Count -gt 0
$targetFootprint = @($launcherState.ownedAgents).Count -gt 0 -or
    @($launcherState.bridgeAgents).Count -gt 0 -or
    @($launcherState.ownedClasspathEntries).Count -gt 0 -or
    @($launcherState.runtimeProperties).Count -gt 0 -or
    @($foreignSmbAgents).Count -gt 0 -or $companionFootprint -or
    (Test-Path -LiteralPath $receiptPath) -or
    $indexedTargetFootprint
$receiptManagedExact = $null -ne $receipt -and
    ([string]$receipt.managedLauncherSha256).ToUpperInvariant() -eq $launcherBeforeHash
$receiptBundleExact = $false
if ($null -ne $receipt -and
        $receipt.PSObject.Properties.Name -contains 'releaseSequence' -and
        $receipt.PSObject.Properties.Name -contains 'coreJarSha256' -and
        [string]$receipt.coreJarSha256 -match '^[0-9A-Fa-f]{64}$') {
    try {
        $receiptBundleExact = [long]$receipt.releaseSequence -eq
                [long]$bundle.releaseSequence -and
            ([string]$receipt.coreJarSha256).ToUpperInvariant() -eq
                ([string]$bundle.coreJarSha256).ToUpperInvariant()
    }
    catch {
        $receiptBundleExact = $false
    }
}
$receiptCoreUpdate = $null -ne $receipt -and [bool]$receipt.coreUpdate
$acceptedPending = $receiptCoreUpdate -and [bool]$acceptedStatus.wellFormed -and
    [long]$acceptedStatus.releaseSequence -eq [long]$receipt.releaseSequence -and
    [string]$acceptedStatus.coreJarSha256 -ceq
        ([string]$receipt.coreJarSha256).ToUpperInvariant()
$fullyInstalledCore = [bool]$launcherState.installedExactCore -and $stableExact -and
    $receiptManagedExact -and ($receiptBundleExact -or $receiptCoreUpdate) -and
    ([bool]$acceptedStatus.exact -or $acceptedPending) -and
    $currentInstallationEntryExact -and $companionsExactCore -and
    @($foreignSmbAgents).Count -eq 0
$bridgeExact = (-not $bridgeApplies) -or (
    [bool]$launcherState.installedExact -and $companionsExact -and
    [bool]$bridgeInitial.filesExact -and
    (Test-SMBRuntimeReceiptBridgeMatches -ReceiptValue $receipt -Desired $bridgeDesired `
        -TargetValue $Target -Mods3DDesired $mods3DDesired))
$fullyInstalled = $fullyInstalledCore -and $bridgeExact
$result.fullyInstalled = $fullyInstalled
$result.coreUpdate = $receiptCoreUpdate
$result.coreUpdatePending = $receiptCoreUpdate -and -not [bool]$acceptedStatus.exact
$result.installedReleaseSequence = if ($null -ne $receipt) {
    [long]$receipt.releaseSequence
} else { $null }
$result.installRequiresRepair = $targetFootprint -and -not $fullyInstalled
$result.targetRootConflictReasons = @($targetRootConflict.reasons)
if ([bool]$result.installRequiresRepair) {
    $result.canInstall = $false
}
if ($Action -eq 'Audit' -or $Action -eq 'Status') {
    Write-SMBRuntimeReport $result
    $result | ConvertTo-Json -Depth 12
    exit 0
}
if ($Action -eq 'Uninstall' -and -not $targetFootprint) {
    Write-SMBRuntimeReport $result
    $result | ConvertTo-Json -Depth 12
    exit 0
}

if (($Action -eq 'Install' -or $Action -eq 'Repair') -and
        -not [string]::IsNullOrEmpty($bridgeRefusal)) {
    $refusalMessage = switch ($bridgeRefusal) {
        'zombiebuddy_present' {
            if ($Target -eq 'Client') {
                'ZombieBuddy is installed in this game, and the 3D mods option is only for the private SIMBAproduz 3D mods pack. Players who use Viewpoint with ZombieBuddy do not need it: keep ZombieBuddy and run UNINSTALL.cmd -Mods3D Off. Nothing was changed.'
            }
            else {
                'ZombieBuddy is in the server start line, and the server bridge is only for the private SIMBAproduz 3D mods pack. Keep ZombieBuddy and run UNINSTALL.cmd -Target Dedicated -InstrumentBridge Off. Nothing was changed.'
            }
        }
        default { 'The SMB Runtime bridge files in the Workshop package failed verification (' + (@($bridgeSource.errors) -join ', ') + '). Nothing was changed.' }
    }
    $result.instrumentBridge['refusalMessage'] = $refusalMessage
    if (-not [string]::IsNullOrWhiteSpace($ReportPath) -and
            (Test-Path -LiteralPath $reportParentPath -PathType Container)) {
        Write-SMBRuntimeReport $result
    }
    throw $refusalMessage
}
if (($Action -eq 'Install' -or $Action -eq 'Repair') -and
        -not [string]::IsNullOrEmpty($pathRefusal)) {
    $gamePathOutside = @($codePagePathsOutside | Where-Object {
        ([string]$_).Equals($gameJar, [StringComparison]::OrdinalIgnoreCase)
    }).Count -gt 0
    $pathWhatToDo = if ($gamePathOutside) {
        'What to do: move the Steam library that holds Project Zomboid to a folder whose path has no ' +
            'accented letters or letters from other alphabets (Steam, Settings, Storage), then run ' +
            'UNINSTALL.cmd again.'
    }
    else {
        'What to do: send this message to SIMBAproduz on the SMB Runtime Workshop page.'
    }
    $pathMessage = 'These paths have letters that the Project Zomboid launcher cannot read, so the ' +
        'game would close as soon as it starts with SMB Runtime: ' +
        (@($codePagePathsOutside) -join '; ') + '. Nothing was changed. ' + $pathWhatToDo
    $result['windowsCodePage']['refusalMessage'] = $pathMessage
    if (-not [string]::IsNullOrWhiteSpace($ReportPath) -and
            (Test-Path -LiteralPath $reportParentPath -PathType Container)) {
        Write-SMBRuntimeReport $result
    }
    throw $pathMessage
}
if (-not [string]::IsNullOrWhiteSpace([string]$processAudit.error)) {
    throw "Unable to audit active Java processes safely: $($processAudit.error)"
}
if (@($processAudit.processIds).Count -gt 0) {
    throw "Close Project Zomboid before $Action. Active PID(s): $(@($processAudit.processIds) -join ',')"
}
if ([bool]$targetRootConflict.conflict) {
    $otherRoots = @($targetRootConflict.claimedGameRoots | Where-Object {
        -not ([string]$_).Equals($gameRootFull, [StringComparison]::OrdinalIgnoreCase)
    })
    $otherRoot = if ($otherRoots.Count -gt 0) { [string]$otherRoots[0] } else { $gameRootFull }
    $targetOption = if ($Target -eq 'Dedicated') { '-Target Dedicated ' } else { '' }
    $uninstallCmd = Join-Path $PSScriptRoot 'UNINSTALL.cmd'
    $uninstallCommand = if (Test-Path -LiteralPath $uninstallCmd -PathType Leaf) {
        '"' + (Get-SMBRuntimeFullPath $uninstallCmd) + '" '
    } else { 'UNINSTALL.cmd ' }
    $uninstallCommand += $targetOption + '-GameRoot "' + $otherRoot + '"'
    Write-SMBRuntimeCommandLine -Label 'Command to run first:' -Command $uninstallCommand
    throw ('SMB Runtime is already installed for another Project Zomboid folder: ' + $otherRoot +
        '. It manages one ' + $(if ($Target -eq 'Dedicated') { 'server' } else { 'game' }) +
        ' folder per Windows user, and that folder still has its start file. What to do: remove SMB Runtime ' +
        'from that folder first with ' + $uninstallCommand + ', then run UNINSTALL.cmd again. ' +
        'Nothing was changed.')
}
if (@($foreignSmbAgents).Count -gt 0) {
    throw 'The selected StateRoot does not own every SMB Runtime agent in the launcher. Uninstall or migrate the previous StateRoot explicitly before continuing.'
}
if (($Action -eq 'Install' -or $Action -eq 'Repair') -and -not [bool]$bundle.valid) {
    throw "Signed Runtime bundle preflight failed: $(@($bundle.errors) -join '; ')"
}
if (($Action -eq 'Install' -or $Action -eq 'Repair') -and -not $supportedGame) {
    throw "SMB Runtime $($bundle.coreVersion) does not support this game JAR. Certified builds: $(@($result.certifiedGameBuilds) -join ', '); uncertified policy: $($bundle.uncertifiedGamePolicy); observed=$gameHash"
}
if ($Action -eq 'Install' -and $targetFootprint -and -not $fullyInstalledCore) {
    throw 'Install accepts only a clean target or an exact idempotent installation. Run Repair for partial, legacy, or externally changed SMB Runtime state.'
}
if (($Action -eq 'Install' -or $Action -eq 'Repair') -and $fullyInstalled -and
        -not $receiptCoreUpdate) {
    $preflight = Invoke-SMBRuntimeBootstrapPreflight -GameRootValue $gameRootFull `
        -BootstrapPath $stableBootstrap -GameJarPath $gameJar `
        -ExpectedGameProfile ([string]$gameSelection.status)
    $result.bootstrapPreflightExecuted = $true
    $result.bootstrapPreflightPassed = [bool]$preflight.passed
    $result.bootstrapPreflightExitCode = $preflight.exitCode
    $result.bootstrapPreflightGameProfile = [string]$preflight.gameProfile
    $result.bootstrapPreflightGameBuild = [string]$preflight.gameBuild
    $result.bootstrapPreflightOutput = (@($preflight.stdout, $preflight.stderr) `
        | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) }) -join
        [Environment]::NewLine
    if (-not [bool]$preflight.passed) {
        throw 'Installed bootstrap failed the authoritative Ed25519/core-load preflight. Run Repair after resolving the reported trust error.'
    }
    Write-SMBRuntimeReport $result
    $result | ConvertTo-Json -Depth 12
    exit 0
}

$managedStateArguments = @{
    LauncherPath = $launcher
    LauncherFormatValue = $launcherFormat
    DesiredAgent = $agentArgument
    DesiredMode = $modeArgument
    DesiredGame = $gameArgument
    OwnedAgentPaths = $ownedAgentPaths
    StableBootstrapPath = $stableBootstrap
    StableConfigPath = $stableConfig
    AcceptedStatePath = $acceptedState
    InstallationsIndexPathValue = $installationsIndexPath
    ReceiptPathValue = $receiptPath
    TargetValue = $Target
    StateRootValue = $stateRootFull
    GameRootValue = $gameRootFull
    BundleValue = $bundle
    BridgeDllPath = $bridgeDllForState
    BridgeJarPath = $bridgeJarForState
    BridgeDesired = $bridgeDesired
    Mods3DDesired = $mods3DDesired
    CompanionPaths = [string[]]@($companionLaunchers)
}

$stamp = [DateTimeOffset]::Now.ToString('yyyyMMdd-HHmmss-fff') + '-' +
    [Guid]::NewGuid().ToString('N')
$transactionBackup = Join-Path $backupRoot ($stamp + '-transaction-' + $launcherName)
$result.transactionBackup = $transactionBackup

$launcherSnapshot = $null
$bootstrapSnapshot = $null
$configSnapshot = $null
$acceptedSnapshot = $null
$receiptSnapshot = $null
$installationsSnapshot = $null
$bridgeDllSnapshot = $null
$bridgeJarSnapshot = $null
$companionSnapshots = [Collections.Generic.List[object]]::new()
$createdBackupPaths = [Collections.Generic.List[string]]::new()
$createdDirectories = [Collections.Generic.List[string]]::new()
$reportParentDirectoriesCreated = [Collections.Generic.List[string]]::new()

try {
    $launcherSnapshot = Get-SMBRuntimeFileSnapshot $launcher
    $bootstrapSnapshot = Get-SMBRuntimeFileSnapshot $stableBootstrap
    $configSnapshot = Get-SMBRuntimeFileSnapshot $stableConfig
    $acceptedSnapshot = Get-SMBRuntimeFileSnapshot $acceptedState
    $receiptSnapshot = Get-SMBRuntimeFileSnapshot $receiptPath
    $installationsSnapshot = Get-SMBRuntimeFileSnapshot $installationsIndexPath
    if ($bridgeApplies) {
        if (-not [string]::IsNullOrWhiteSpace($stableBridgeDll)) {
            $bridgeDllSnapshot = Get-SMBRuntimeFileSnapshot $stableBridgeDll
        }
        $bridgeJarSnapshot = Get-SMBRuntimeFileSnapshot $stableBridgeJar
    }
    foreach ($companion in $companionInitial) {
        $companionSnapshots.Add([ordered]@{
            name = 'companion:' + (Split-Path -Leaf ([string]$companion.launcher))
            path = [string]$companion.launcher
            snapshot = Get-SMBRuntimeFileSnapshot ([string]$companion.launcher)
        })
    }
    $backupsContainer = Join-Path $stateRootFull 'backups'
    if ($stableRootRelocated) {
        New-SMBRuntimeAsciiBootstrapContainer -PathValue $asciiBootstrapContainer `
            -CreatedDirectories $createdDirectories
    }
    foreach ($requiredDirectory in @($stateRootFull, $stableRoot, $receiptRoot,
            $backupsContainer, $backupRoot)) {
        New-SMBRuntimeTrackedDirectory -PathValue $requiredDirectory `
            -CreatedDirectories $createdDirectories
    }
    if (-not [string]::IsNullOrWhiteSpace($reportParentPath)) {
        New-SMBRuntimeTrackedDirectory -PathValue $reportParentPath `
            -CreatedDirectories $createdDirectories
        foreach ($reportDirectory in @($reportParentDirectories)) {
            if (@($createdDirectories) -contains [string]$reportDirectory) {
                $reportParentDirectoriesCreated.Add([string]$reportDirectory)
            }
        }
        $result.reportParentDirectoriesCreated = @($reportParentDirectoriesCreated)
    }
    $createdBackupPaths.Add($transactionBackup)
    Set-SMBRuntimeBytesAtomic -PathValue $transactionBackup `
        -Bytes $launcherBeforeBytes
    if ((Get-SMBRuntimeSha256 $transactionBackup) -ne $launcherBeforeHash) {
        throw 'Transaction backup verification failed.'
    }
    foreach ($companion in $companionInitial) {
        $companionTransactionBackup = Join-Path $backupRoot ($stamp + '-transaction-' +
            (Split-Path -Leaf ([string]$companion.launcher)))
        $createdBackupPaths.Add($companionTransactionBackup)
        Set-SMBRuntimeBytesAtomic -PathValue $companionTransactionBackup `
            -Bytes ([byte[]]$companion.bytes)
        if ((Get-SMBRuntimeSha256 $companionTransactionBackup) -ne [string]$companion.sha256) {
            throw 'Transaction backup verification failed: ' + [string]$companion.launcher
        }
        if ((Get-SMBRuntimeSha256 ([string]$companion.launcher)) -ne [string]$companion.sha256) {
            throw 'Launcher changed after audit and before transaction: ' + [string]$companion.launcher
        }
    }
    if ($Action -eq 'Install' -or $Action -eq 'Repair') {
        $baselineBackup = $null
        $baselineHash = $null
        if ($null -ne $receipt -and
                ([string]$receipt.managedLauncherSha256).ToUpperInvariant() -eq
                    $launcherBeforeHash) {
            $candidate = Get-SMBRuntimeFullPath ([string]$receipt.baselineBackup)
            if ((Test-Path -LiteralPath $candidate -PathType Leaf) -and
                    (Get-SMBRuntimeSha256 $candidate) -eq
                        ([string]$receipt.baselineLauncherSha256).ToUpperInvariant()) {
                $baselineBackup = $candidate
                $baselineHash = ([string]$receipt.baselineLauncherSha256).ToUpperInvariant()
            }
        }
        if ($null -eq $baselineBackup -and $null -ne $releasedBaseline) {
            $baselineBackup = [string]$releasedBaseline.path
            $baselineHash = [string]$releasedBaseline.sha256
            $result['releasedBaselineReused'] = $true
        }
        if ($null -eq $baselineBackup) {
            $baselineBackup = Join-Path $backupRoot ($stamp + '-baseline-' + $launcherName)
            $baselineBytes = if (@($launcherState.ownedAgents).Count -eq 0 -and
                    @($launcherState.bridgeAgents).Count -eq 0 -and
                    @($launcherState.ownedClasspathEntries).Count -eq 0 -and
                    @($launcherState.runtimeProperties).Count -eq 0) {
                $launcherBeforeBytes
            }
            else {
                [Text.UTF8Encoding]::new($false).GetBytes($cleanLauncherText)
            }
            $createdBackupPaths.Add($baselineBackup)
            Set-SMBRuntimeBytesAtomic -PathValue $baselineBackup `
                -Bytes $baselineBytes
            $baselineHash = Get-SMBRuntimeSha256 $baselineBackup
        }
        $companionReceiptEntries = [Collections.Generic.List[object]]::new()
        foreach ($companion in $companionInitial) {
            $companionName = Split-Path -Leaf ([string]$companion.launcher)
            $companionBaseline = $null
            $companionBaselineHash = $null
            $companionEntry = $companion.receiptEntry
            if ([bool]$companion.receiptManagedExact) {
                $candidate = Get-SMBRuntimeFullPath ([string]$companionEntry.baselineBackup)
                if ((Test-Path -LiteralPath $candidate -PathType Leaf) -and
                        (Get-SMBRuntimeSha256 $candidate) -eq
                            ([string]$companionEntry.baselineLauncherSha256).ToUpperInvariant()) {
                    $companionBaseline = $candidate
                    $companionBaselineHash = ([string]$companionEntry.baselineLauncherSha256).ToUpperInvariant()
                }
            }
            if ($null -eq $companionBaseline) {
                $companionBaseline = Join-Path $backupRoot ($stamp + '-baseline-' + $companionName)
                $companionBaselineBytes = if (-not [bool]$companion.footprint) {
                    [byte[]]$companion.bytes
                }
                else {
                    [Text.UTF8Encoding]::new($false).GetBytes([string]$companion.cleanText)
                }
                $createdBackupPaths.Add($companionBaseline)
                Set-SMBRuntimeBytesAtomic -PathValue $companionBaseline `
                    -Bytes $companionBaselineBytes
                $companionBaselineHash = Get-SMBRuntimeSha256 $companionBaseline
            }
            $companionReceiptEntries.Add([ordered]@{
                launcher = [string]$companion.launcher
                baselineBackup = $companionBaseline
                baselineLauncherSha256 = $companionBaselineHash
                managedLauncherSha256 = $null
            })
        }

        $currentHash = Get-SMBRuntimeSha256 $launcher
        if ($currentHash -ne $launcherBeforeHash) {
            throw 'Launcher changed after audit and before transaction.'
        }
        $bootstrapBytes = [IO.File]::ReadAllBytes([string]$bundle.bootstrap)
        Set-SMBRuntimeBytesAtomic -PathValue $stableBootstrap -Bytes $bootstrapBytes
        if ((Get-SMBRuntimeSha256 $stableBootstrap) -ne [string]$bundle.bootstrapSha256) {
            throw 'Stable bootstrap copy verification failed.'
        }
        if ($bridgeApplies -and $bridgeDesired) {
            New-SMBRuntimeTrackedDirectory -PathValue $bridgeFolder `
                -CreatedDirectories $createdDirectories
            $bridgeCopies = @(@{ source = [string]$bridgeSource.jar; target = $stableBridgeJar; hash = $SMB_RUNTIME_INSTRUMENT_JAR_SHA256 })
            if (-not [string]::IsNullOrWhiteSpace($stableBridgeDll)) {
                $bridgeCopies = @(@{ source = [string]$bridgeSource.dll; target = $stableBridgeDll; hash = $SMB_RUNTIME_INSTRUMENT_DLL_SHA256 }) + $bridgeCopies
            }
            foreach ($bridgeCopy in $bridgeCopies) {
                $bridgeBytes = [IO.File]::ReadAllBytes($bridgeCopy.source)
                if ((Get-SMBRuntimeBytesSha256 $bridgeBytes) -ne $bridgeCopy.hash) {
                    throw 'Instrument bridge source changed after audit: ' + $bridgeCopy.source
                }
                Set-SMBRuntimeBytesAtomic -PathValue $bridgeCopy.target -Bytes $bridgeBytes
                if ((Get-SMBRuntimeSha256 $bridgeCopy.target) -ne $bridgeCopy.hash) {
                    throw 'Instrument bridge copy verification failed: ' + $bridgeCopy.target
                }
            }
        }
        $configValue = [ordered]@{
            schema = $SMB_RUNTIME_CONFIG_SCHEMA
            coreRoot = Get-SMBRuntimeFullPath ([string]$bundle.coreRoot)
            moduleSearchRoots = @(
                Get-SMBRuntimeModuleSearchRoots `
                    -RuntimeRootValue $runtimeRootFull `
                    -GameRootValue $gameRootFull
            )
        }
        Set-SMBRuntimeJsonAtomic -PathValue $stableConfig -Value $configValue
        $configVerify = Get-SMBRuntimeBootstrapConfigState -PathValue $stableConfig `
            -ExpectedCoreRoot ([string]$bundle.coreRoot)
        if (-not [bool]$configVerify.valid) {
            throw "Stable bootstrap config verification failed: $($configVerify.error)"
        }
        $acceptedBeforePreflight = Get-SMBRuntimeAcceptedStateStatus `
            -PathValue $acceptedState -ExpectedReleaseSequence $bundle.releaseSequence `
            -ExpectedCoreHash ([string]$bundle.coreJarSha256).ToUpperInvariant()
        if ([bool]$acceptedBeforePreflight.exists -and
                -not [bool]$acceptedBeforePreflight.wellFormed) {
            if ($Action -ne 'Repair' -or -not $receiptBundleExact) {
                throw 'accepted-core.state is malformed. Repair is allowed only when a trusted target receipt matches the signed bundle.'
            }
            $acceptedText = [string]$bundle.releaseSequence + "`n" +
                ([string]$bundle.coreJarSha256).ToUpperInvariant() + "`n"
            Set-SMBRuntimeBytesAtomic -PathValue $acceptedState `
                -Bytes ([Text.Encoding]::ASCII.GetBytes($acceptedText))
        }
        elseif ([bool]$acceptedBeforePreflight.wellFormed) {
            if ([long]$acceptedBeforePreflight.releaseSequence -gt
                    [long]$bundle.releaseSequence) {
                throw 'The accepted core sequence is newer than this signed bundle; downgrade is blocked.'
            }
            if ([long]$acceptedBeforePreflight.releaseSequence -eq
                    [long]$bundle.releaseSequence -and
                    [string]$acceptedBeforePreflight.coreJarSha256 -ne
                        ([string]$bundle.coreJarSha256).ToUpperInvariant()) {
                throw 'The accepted core hash conflicts with this bundle at the same release sequence.'
            }
        }
        $preflight = Invoke-SMBRuntimeBootstrapPreflight -GameRootValue $gameRootFull `
            -BootstrapPath $stableBootstrap -GameJarPath $gameJar `
        -ExpectedGameProfile ([string]$gameSelection.status)
        $result.bootstrapPreflightExecuted = $true
        $result.bootstrapPreflightPassed = [bool]$preflight.passed
        $result.bootstrapPreflightExitCode = $preflight.exitCode
        $result.bootstrapPreflightGameProfile = [string]$preflight.gameProfile
        $result.bootstrapPreflightGameBuild = [string]$preflight.gameBuild
        $result.bootstrapPreflightOutput = (@($preflight.stdout, $preflight.stderr) `
            | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) }) -join
            [Environment]::NewLine
        if (-not [bool]$preflight.passed) {
            throw 'Stable bootstrap failed the authoritative Ed25519/core-load preflight.'
        }
        $acceptedVerify = Get-SMBRuntimeAcceptedStateStatus -PathValue $acceptedState `
            -ExpectedReleaseSequence $bundle.releaseSequence `
            -ExpectedCoreHash ([string]$bundle.coreJarSha256).ToUpperInvariant()
        if (-not [bool]$acceptedVerify.exact) {
            throw "accepted-core.state verification failed: $($acceptedVerify.error)"
        }
        $commitProcessAudit = Get-SMBRuntimeActiveProcessAudit
        $result.commitProcessAuditExecuted = $true
        $result.commitRunningGameProcessIds = @($commitProcessAudit.processIds)
        $result.commitProcessAuditError = [string]$commitProcessAudit.error
        if (-not [string]::IsNullOrWhiteSpace([string]$commitProcessAudit.error)) {
            throw "Unable to audit active Java processes safely immediately before launcher commit: $($commitProcessAudit.error)"
        }
        if (@($commitProcessAudit.processIds).Count -gt 0) {
            throw "Close Project Zomboid before $Action. Active PID(s) detected immediately before launcher commit: $(@($commitProcessAudit.processIds) -join ',')"
        }
        $installedBytes = [Text.UTF8Encoding]::new($false).GetBytes($installLauncherText)
        Set-SMBRuntimeBytesAtomic -PathValue $launcher -Bytes $installedBytes
        $verifyText = [IO.File]::ReadAllText($launcher)
        $verifyState = Get-SMBRuntimeLauncherState -Text $verifyText -Format $launcherFormat `
            -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
            -OwnedAgentPaths $ownedAgentPaths `
            -BridgeDllPath $bridgeDllForState -BridgeDesired $bridgeDesired `
            -BridgeJarPath $serverBridgeJarForState -Mods3DDesired $mods3DDesired
        if (-not [bool]$verifyState.installedExact) {
            throw 'Post-write verification did not find the exact stable bootstrap contract.'
        }
        for ($companionIndex = 0; $companionIndex -lt $companionInitial.Count; $companionIndex++) {
            $companion = $companionInitial[$companionIndex]
            $companionPath = [string]$companion.launcher
            Set-SMBRuntimeBytesAtomic -PathValue $companionPath -Bytes (
                [Text.UTF8Encoding]::new($false).GetBytes([string]$companion.installText))
            $companionVerify = Get-SMBRuntimeLauncherState `
                -Text ([IO.File]::ReadAllText($companionPath)) -Format $launcherFormat `
                -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
                -OwnedAgentPaths $ownedAgentPaths -BridgeDllPath '' `
                -BridgeDesired $bridgeDesired -BridgeJarPath $serverBridgeJarForState
            if (-not [bool]$companionVerify.installedExact) {
                throw 'Post-write verification did not find the exact stable bootstrap contract in ' + $companionPath
            }
            $companionReceiptEntries[$companionIndex]['managedLauncherSha256'] =
                Get-SMBRuntimeSha256 $companionPath
        }
        if ($bridgeApplies -and -not $bridgeDesired) {
            Remove-SMBRuntimeBridgeFiles -Files $bridgeFiles -Folder $bridgeFolder `
                -StableRootValue $stableRoot
        }
        $managedHash = Get-SMBRuntimeSha256 $launcher
        $receiptValue = [ordered]@{
            schema = 'smb-runtime-target-receipt-v1'
            target = $Target
            gameRoot = $gameRootFull
            launcher = $launcher
            launcherFormat = $launcherFormat
            baselineBackup = $baselineBackup
            baselineLauncherSha256 = $baselineHash
            managedLauncherSha256 = $managedHash
            stableBootstrap = $stableBootstrap
            stableBootstrapSha256 = [string]$bundle.bootstrapSha256
            coreRoot = Get-SMBRuntimeFullPath ([string]$bundle.coreRoot)
            coreJarSha256 = [string]$bundle.coreJarSha256
            releaseSequence = $bundle.releaseSequence
            installedAt = [DateTimeOffset]::Now.ToString('o')
            lastAction = $Action
        }
        if ($bridgeApplies -and $bridgeDesired) {
            $receiptValue['instrumentBridge'] = $true
            if ($Target -eq 'Client') {
                $receiptValue['instrumentDllSha256'] = $SMB_RUNTIME_INSTRUMENT_DLL_SHA256
            }
            $receiptValue['instrumentJarSha256'] = $SMB_RUNTIME_INSTRUMENT_JAR_SHA256
            if ($Target -eq 'Client') {
                $receiptValue['mods3D'] = [bool]$mods3DDesired
            }
        }
        if ($companionReceiptEntries.Count -gt 0) {
            $receiptValue[$SMB_RUNTIME_RECEIPT_COMPANION_FIELD] = @($companionReceiptEntries)
        }
        Set-SMBRuntimeJsonAtomic -PathValue $receiptPath -Value $receiptValue
        $seedEntries = if ([bool]$installationsIndex.valid) {
            @($installationsIndex.entries)
        }
        else {
            $recoveredEntries = [Collections.Generic.List[object]]::new()
            foreach ($knownTarget in @('client', 'dedicated')) {
                $knownReceipt = Join-Path $receiptRoot ($knownTarget + '.json')
                $entry = Get-SMBRuntimeReceiptInstallationEntry `
                    -ReceiptPath $knownReceipt -ExpectedTarget $knownTarget `
                    -StateRootValue $stateRootFull
                if ($null -ne $entry) {
                    $recoveredEntries.Add($entry)
                }
            }
            @($recoveredEntries)
        }
        $currentEntry = [ordered]@{
            target = $targetName
            gameRoot = $gameRootFull
            launcher = $launcher
        }
        $updatedEntries = Get-SMBRuntimeUpdatedInstallationEntries `
            -Entries $seedEntries -TargetName $targetName -Replacement $currentEntry
        $indexValue = [ordered]@{
            schema = $SMB_RUNTIME_INSTALLATIONS_SCHEMA
            entries = @($updatedEntries)
        }
        Set-SMBRuntimeJsonAtomic -PathValue $installationsIndexPath -Value $indexValue
        $indexVerify = Get-SMBRuntimeInstallationsIndex -PathValue $installationsIndexPath
        $indexEntryVerify = [bool]$indexVerify.valid -and
            @($indexVerify.entries | Where-Object {
                ([string]$_.target).ToLowerInvariant() -eq $targetName -and
                ([string]$_.gameRoot).Equals($gameRootFull,
                    [StringComparison]::OrdinalIgnoreCase) -and
                ([string]$_.launcher).Equals($launcher,
                    [StringComparison]::OrdinalIgnoreCase)
            }).Count -eq 1
        if (-not $indexEntryVerify) {
            throw "Installations index verification failed: $($indexVerify.error)"
        }
        $result.writesPerformed = $true
        $result.launcherInstalledExact = $true
        $result.launcherAfterSha256 = $managedHash
        $result.stableBootstrapSha256 = Get-SMBRuntimeSha256 $stableBootstrap
        $result.stableExact = $true
        $result.acceptedStateWellFormed = $true
        $result.acceptedExact = $true
        $result.installationsIndexValid = $true
        $result.installationsIndexError = ''
        $result.installationEntryExact = $true
        $result.receiptValid = $true
    }
    else {
        $exactBytes = $null
        $uninstalled = if ($launcherFormat -eq 'json') {
            Get-SMBRuntimeUninstalledJsonBytes -Bytes $launcherBeforeBytes -Text $launcherText -State $launcherState
        } else { $null }
        if ($null -ne $receipt -and
                ([string]$receipt.managedLauncherSha256).ToUpperInvariant() -eq $launcherBeforeHash) {
            $candidate = Get-SMBRuntimeFullPath ([string]$receipt.baselineBackup)
            $allowed = Get-SMBRuntimeFullPath $backupRoot
            if ($candidate.StartsWith($allowed + '\', [StringComparison]::OrdinalIgnoreCase) -and
                    (Test-Path -LiteralPath $candidate -PathType Leaf) -and
                    (Get-SMBRuntimeSha256 $candidate) -eq
                        ([string]$receipt.baselineLauncherSha256).ToUpperInvariant()) {
                $candidateText = [IO.File]::ReadAllText($candidate)
                $candidateState = Get-SMBRuntimeLauncherState -Text $candidateText `
                    -Format $launcherFormat -DesiredAgent $agentArgument `
                    -DesiredMode $modeArgument -DesiredGame $gameArgument `
                    -OwnedAgentPaths $ownedAgentPaths `
                    -BridgeDllPath $bridgeDllForState -BridgeDesired $false `
                    -BridgeJarPath $serverBridgeJarForState
                if (@($candidateState.ownedAgents).Count -eq 0 -and
                        @($candidateState.bridgeAgents).Count -eq 0 -and
                        @($candidateState.ownedClasspathEntries).Count -eq 0 -and
                        @($candidateState.runtimeProperties).Count -eq 0 -and
                        ($null -eq $uninstalled -or
                            ((ConvertFrom-SMBRuntimeJson -Text $candidateText) |
                                ConvertTo-Json -Depth 32 -Compress) -ceq $uninstalled.compact)) {
                    $exactBytes = [IO.File]::ReadAllBytes($candidate)
                }
            }
        }
        $commitProcessAudit = Get-SMBRuntimeActiveProcessAudit
        $result.commitProcessAuditExecuted = $true
        $result.commitRunningGameProcessIds = @($commitProcessAudit.processIds)
        $result.commitProcessAuditError = [string]$commitProcessAudit.error
        if (-not [string]::IsNullOrWhiteSpace([string]$commitProcessAudit.error)) {
            throw "Unable to audit active Java processes safely immediately before launcher commit: $($commitProcessAudit.error)"
        }
        if (@($commitProcessAudit.processIds).Count -gt 0) {
            throw "Close Project Zomboid before $Action. Active PID(s) detected immediately before launcher commit: $(@($commitProcessAudit.processIds) -join ',')"
        }
        if ($null -ne $exactBytes) {
            Set-SMBRuntimeBytesAtomic -PathValue $launcher -Bytes $exactBytes
            $result.exactBaselineRestored = $true
        }
        elseif ($null -ne $uninstalled) {
            Set-SMBRuntimeBytesAtomic -PathValue $launcher -Bytes $uninstalled.bytes
            $result.surgicalRemoval = $true
            $result['surgicalMode'] = $uninstalled.mode
        }
        else {
            $cleanBytes = [Text.UTF8Encoding]::new($false).GetBytes($cleanLauncherText)
            Set-SMBRuntimeBytesAtomic -PathValue $launcher -Bytes $cleanBytes
            $result.surgicalRemoval = $true
        }
        $verifyText = [IO.File]::ReadAllText($launcher)
        $verifyState = Get-SMBRuntimeLauncherState -Text $verifyText -Format $launcherFormat `
            -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
            -OwnedAgentPaths $ownedAgentPaths `
            -BridgeDllPath $bridgeDllForState -BridgeDesired $false `
            -BridgeJarPath $serverBridgeJarForState
        if (@($verifyState.ownedAgents).Count -ne 0 -or
                @($verifyState.bridgeAgents).Count -ne 0 -or
                @($verifyState.ownedClasspathEntries).Count -ne 0 -or
                @($verifyState.runtimeProperties).Count -ne 0) {
            throw 'Post-uninstall verification found residual SMB Runtime arguments.'
        }
        $companionResults = [Collections.Generic.List[object]]::new()
        foreach ($companion in $companionInitial) {
            $companionPath = [string]$companion.launcher
            $companionExactBytes = $null
            $companionEntry = $companion.receiptEntry
            if ([bool]$companion.receiptManagedExact) {
                $candidate = Get-SMBRuntimeFullPath ([string]$companionEntry.baselineBackup)
                $allowed = Get-SMBRuntimeFullPath $backupRoot
                if ($candidate.StartsWith($allowed + '\', [StringComparison]::OrdinalIgnoreCase) -and
                        (Test-Path -LiteralPath $candidate -PathType Leaf) -and
                        (Get-SMBRuntimeSha256 $candidate) -eq
                            ([string]$companionEntry.baselineLauncherSha256).ToUpperInvariant()) {
                    $candidateState = Get-SMBRuntimeLauncherState `
                        -Text ([IO.File]::ReadAllText($candidate)) -Format $launcherFormat `
                        -DesiredAgent $agentArgument -DesiredMode $modeArgument `
                        -DesiredGame $gameArgument -OwnedAgentPaths $ownedAgentPaths `
                        -BridgeDllPath '' -BridgeDesired $false `
                        -BridgeJarPath $serverBridgeJarForState
                    if (@($candidateState.ownedAgents).Count -eq 0 -and
                            @($candidateState.bridgeAgents).Count -eq 0 -and
                            @($candidateState.runtimeProperties).Count -eq 0) {
                        $companionExactBytes = [IO.File]::ReadAllBytes($candidate)
                    }
                }
            }
            if ($null -ne $companionExactBytes) {
                Set-SMBRuntimeBytesAtomic -PathValue $companionPath -Bytes $companionExactBytes
            }
            elseif ([bool]$companion.footprint) {
                Set-SMBRuntimeBytesAtomic -PathValue $companionPath -Bytes (
                    [Text.UTF8Encoding]::new($false).GetBytes([string]$companion.cleanText))
            }
            $companionVerify = Get-SMBRuntimeLauncherState `
                -Text ([IO.File]::ReadAllText($companionPath)) -Format $launcherFormat `
                -DesiredAgent $agentArgument -DesiredMode $modeArgument -DesiredGame $gameArgument `
                -OwnedAgentPaths $ownedAgentPaths -BridgeDllPath '' -BridgeDesired $false `
                -BridgeJarPath $serverBridgeJarForState
            if (@($companionVerify.ownedAgents).Count -ne 0 -or
                    @($companionVerify.bridgeAgents).Count -ne 0 -or
                    @($companionVerify.runtimeProperties).Count -ne 0) {
                throw 'Post-uninstall verification found residual SMB Runtime arguments in ' + $companionPath
            }
            $companionResults.Add([ordered]@{
                launcher = $companionPath
                exactBaselineRestored = $null -ne $companionExactBytes
                surgicalRemoval = $null -eq $companionExactBytes -and [bool]$companion.footprint
            })
        }
        $result['companionRemoval'] = @($companionResults)
        if ($bridgeApplies) {
            Remove-SMBRuntimeBridgeFiles -Files $bridgeFiles -Folder $bridgeFolder `
                -StableRootValue $stableRoot
        }
        if (Test-Path -LiteralPath $receiptPath -PathType Leaf) {
            Remove-Item -LiteralPath $receiptPath -Force
        }
        if ([bool]$installationsIndex.valid) {
            $entryForThisLauncher = @($installationsIndex.entries | Where-Object {
                ([string]$_.target).ToLowerInvariant() -eq $targetName -and
                ([string]$_.gameRoot).Equals($gameRootFull,
                    [StringComparison]::OrdinalIgnoreCase) -and
                ([string]$_.launcher).Equals($launcher,
                    [StringComparison]::OrdinalIgnoreCase)
            }).Count -eq 1
            $updatedEntries = if ($entryForThisLauncher) {
                Get-SMBRuntimeUpdatedInstallationEntries `
                    -Entries @($installationsIndex.entries) `
                    -TargetName $targetName -Replacement $null
            }
            else {
                @($installationsIndex.entries)
            }
            $indexValue = [ordered]@{
                schema = $SMB_RUNTIME_INSTALLATIONS_SCHEMA
                entries = @($updatedEntries)
            }
            Set-SMBRuntimeJsonAtomic -PathValue $installationsIndexPath -Value $indexValue
            $indexVerify = Get-SMBRuntimeInstallationsIndex `
                -PathValue $installationsIndexPath
            if (-not [bool]$indexVerify.valid) {
                throw "Installations index verification failed during uninstall: $($indexVerify.error)"
            }
            $otherTargetName = if ($targetName -eq 'client') {
                'dedicated'
            }
            else { 'client' }
            $otherReceiptPath = Join-Path $receiptRoot ($otherTargetName + '.json')
            $otherReceiptFootprint = Test-Path -LiteralPath $otherReceiptPath
            $otherLauncherCandidates = [Collections.Generic.HashSet[string]]::new(
                [StringComparer]::OrdinalIgnoreCase)
            foreach ($otherEntry in @($indexVerify.entries | Where-Object {
                    ([string]$_.target).ToLowerInvariant() -eq $otherTargetName
                })) {
                $null = $otherLauncherCandidates.Add(
                    (Get-SMBRuntimeFullPath ([string]$otherEntry.launcher)))
            }
            $otherLauncherNames = if ($otherTargetName -eq 'client') {
                @('ProjectZomboid64.json')
            }
            else { @($SMB_RUNTIME_DEDICATED_LAUNCHER_NAMES) + @($SMB_RUNTIME_STEAM_DEDICATED_COMPANIONS) }
            $otherReceiptRootValue = Get-SMBRuntimeReceiptGameRoot `
                -ReceiptPath $otherReceiptPath `
                -ExpectedTarget $(if ($otherTargetName -eq 'client') {
                    'Client'
                } else { 'Dedicated' }) `
                -LauncherNames $otherLauncherNames -StateRootValue $stateRootFull
            foreach ($otherLauncherName in @($otherLauncherNames)) {
                if ($null -ne $otherReceiptRootValue) {
                    $otherReceiptLauncher = Get-SMBRuntimeFullPath (
                        Join-Path $otherReceiptRootValue $otherLauncherName)
                    if (Test-Path -LiteralPath $otherReceiptLauncher -PathType Leaf) {
                        $null = $otherLauncherCandidates.Add($otherReceiptLauncher)
                    }
                }
                $sameRootOtherLauncher = Get-SMBRuntimeFullPath (
                    Join-Path $gameRootFull $otherLauncherName)
                if (Test-Path -LiteralPath $sameRootOtherLauncher -PathType Leaf) {
                    $null = $otherLauncherCandidates.Add($sameRootOtherLauncher)
                }
            }
            $otherLauncherFootprint = $false
            foreach ($otherLauncherCandidate in @($otherLauncherCandidates)) {
                if (-not (Test-Path -LiteralPath $otherLauncherCandidate -PathType Leaf)) {
                    continue
                }
                try {
                    $otherFormat = if ($otherTargetName -eq 'client') { 'json' } else { 'batch' }
                    $otherAgent = if ($otherTargetName -eq 'client') {
                        '-Djava.system.class.loader=' +
                            $SMB_RUNTIME_APPLICATION_CLASS_LOADER
                    }
                    else { '-javaagent:"' + $stableBootstrap + '"' }
                    $otherMode = '-Dsmb.runtime.mode=' +
                        $(if ($otherTargetName -eq 'client') { 'auto' } else { 'server' })
                    $otherGameJar = Get-SMBRuntimeFullPath (Join-Path (
                            Split-Path -Parent $otherLauncherCandidate) 'projectzomboid.jar')
                    $otherGameArgument = if ($otherFormat -eq 'json') {
                        '-Dsmb.runtime.gameJar=' + $otherGameJar
                    }
                    else {
                        '-Dsmb.runtime.gameJar="' + $otherGameJar + '"'
                    }
                    $otherText = [IO.File]::ReadAllText($otherLauncherCandidate)
                    $otherBridgeDll = if ($otherTargetName -eq 'client') {
                        Get-SMBRuntimeFullPath (Join-Path $stableRoot $SMB_RUNTIME_INSTRUMENT_DLL_NAME)
                    } else { '' }
                    $otherBridgeJar = if ($otherTargetName -eq 'client') { '' } else {
                        Get-SMBRuntimeFullPath (Join-Path (Join-Path $stableRoot `
                            $SMB_RUNTIME_DEDICATED_BRIDGE_FOLDER) $SMB_RUNTIME_INSTRUMENT_JAR_NAME)
                    }
                    $otherState = Get-SMBRuntimeLauncherState -Text $otherText `
                        -Format $otherFormat -DesiredAgent $otherAgent `
                        -DesiredMode $otherMode -DesiredGame $otherGameArgument `
                        -OwnedAgentPaths $ownedAgentPaths `
                        -BridgeDllPath $otherBridgeDll -BridgeDesired $false `
                        -BridgeJarPath $otherBridgeJar
                    if (@($otherState.ownedAgents).Count -gt 0 -or
                            @($otherState.bridgeAgents).Count -gt 0 -or
                            @($otherState.ownedClasspathEntries).Count -gt 0 -or
                            @($otherState.runtimeProperties).Count -gt 0) {
                        $otherLauncherFootprint = $true
                        break
                    }
                }
                catch {
                    $otherLauncherFootprint = $true
                    break
                }
            }
            if ($entryForThisLauncher -and @($indexVerify.entries).Count -eq 0 -and
                    -not $otherReceiptFootprint -and -not $otherLauncherFootprint) {
                foreach ($managedPath in @($stableConfig, $stableBootstrap,
                        $acceptedState)) {
                    if (Test-Path -LiteralPath $managedPath -PathType Leaf) {
                        Remove-Item -LiteralPath $managedPath -Force
                    }
                }
                $result.sharedBootstrapRemoved = $true
            }
            elseif ($entryForThisLauncher -and @($indexVerify.entries).Count -eq 0) {
                $result.warnings = @($result.warnings) +
                    'Shared bootstrap preserved because another target receipt or launcher may still reference it.'
            }
            $result.installationsIndexValid = $true
            $result.installationsIndexError = ''
            $result.installationEntryExact = $false
        }
        else {
            $result.warnings = @($result.warnings) +
                'Shared bootstrap preserved because installations.json is missing or invalid.'
        }
        $result.writesPerformed = $true
        $result.launcherInstalledExact = $false
        $result.launcherAfterSha256 = Get-SMBRuntimeSha256 $launcher
        $result.receiptValid = $false
    }
    $postState = Update-SMBRuntimeResultManagedState -ResultValue $result `
        -Arguments $managedStateArguments
    if (($Action -eq 'Install' -or $Action -eq 'Repair') -and
            -not [bool]$postState.fullyInstalled) {
        $inexact = [Collections.Generic.List[string]]::new()
        if (-not [bool]$postState.launcherState.installedExact) { $inexact.Add('launcher') }
        if (-not [bool]$postState.stableExact) { $inexact.Add('bootstrap') }
        if (-not [bool]$postState.acceptedState.exact) { $inexact.Add('accepted-state') }
        if (-not [bool]$postState.installationEntryExact) { $inexact.Add('index') }
        if ($null -eq $postState.receipt) { $inexact.Add('receipt') }
        elseif (([string]$postState.receipt.managedLauncherSha256).ToUpperInvariant() -ne
                [string]$postState.launcherHash) { $inexact.Add('receipt-launcher-hash') }
        if (@($postState.foreignSmbAgentArguments).Count -gt 0) {
            $inexact.Add('foreign-smb-agent')
        }
        throw ('Post-transaction state is not a complete exact installation: ' +
            (@($inexact) -join ', '))
    }
    if ($Action -eq 'Uninstall' -and [bool]$postState.targetFootprint) {
        throw 'Post-transaction state still contains a target-specific Runtime footprint.'
    }
    Write-SMBRuntimeReport $result
}
catch {
    $originalError = $_.Exception
    $rollbackFailures = [Collections.Generic.List[string]]::new()
    $rollbackItems = @(
        [ordered]@{ name = 'launcher'; path = $launcher; snapshot = $launcherSnapshot },
        [ordered]@{ name = 'bootstrap'; path = $stableBootstrap; snapshot = $bootstrapSnapshot },
        [ordered]@{ name = 'config'; path = $stableConfig; snapshot = $configSnapshot },
        [ordered]@{ name = 'accepted'; path = $acceptedState; snapshot = $acceptedSnapshot },
        [ordered]@{ name = 'receipt'; path = $receiptPath; snapshot = $receiptSnapshot },
        [ordered]@{ name = 'installations'; path = $installationsIndexPath; snapshot = $installationsSnapshot },
        [ordered]@{ name = 'bridge-dll'; path = $stableBridgeDll; snapshot = $bridgeDllSnapshot },
        [ordered]@{ name = 'bridge-jar'; path = $stableBridgeJar; snapshot = $bridgeJarSnapshot }
    ) + @($companionSnapshots)
    foreach ($item in $rollbackItems) {
        if ($null -eq $item.snapshot) {
            continue
        }
        try {
            Restore-SMBRuntimeFileSnapshot -PathValue ([string]$item.path) `
                -Snapshot $item.snapshot
            if (-not (Test-SMBRuntimeFileSnapshotRestored `
                    -PathValue ([string]$item.path) -Snapshot $item.snapshot)) {
                throw 'post-restore verification failed'
            }
        }
        catch {
            $rollbackFailures.Add(([string]$item.name) + ': ' +
                $_.Exception.Message)
        }
    }
    foreach ($createdBackup in @($createdBackupPaths)) {
        try {
            if (Test-Path -LiteralPath $createdBackup) {
                Remove-Item -LiteralPath $createdBackup -Force
            }
            if (Test-Path -LiteralPath $createdBackup) {
                throw 'created backup still exists after rollback cleanup'
            }
        }
        catch {
            $rollbackFailures.Add('backup cleanup: ' + $_.Exception.Message)
        }
    }
    foreach ($createdDirectory in @($createdDirectories |
            Where-Object { @($reportParentDirectoriesCreated) -notcontains [string]$_ } |
            Sort-Object Length -Descending)) {
        try {
            if (Test-Path -LiteralPath $createdDirectory -PathType Container) {
                $children = @(Get-ChildItem -LiteralPath $createdDirectory -Force)
                if ($children.Count -ne 0) {
                    throw 'created directory is not empty after rollback'
                }
                Remove-Item -LiteralPath $createdDirectory -Force
            }
            if (Test-Path -LiteralPath $createdDirectory) {
                throw 'created directory still exists after rollback cleanup'
            }
        }
        catch {
            $rollbackFailures.Add('directory cleanup: ' + $createdDirectory +
                ': ' + $_.Exception.Message)
        }
    }
    if (@($reportParentDirectoriesCreated).Count -gt 0) {
        $result.warnings = @($result.warnings) +
            'ReportPath parent directories created for this transaction were preserved so the diagnostic report remains available.'
    }
    $result.rollbackPerformed = $true
    $result.rollbackSucceeded = $rollbackFailures.Count -eq 0
    $result.rollbackErrors = @($rollbackFailures)
    $result.exactBaselineRestored = $false
    $result.surgicalRemoval = $false
    $result.sharedBootstrapRemoved = $false
    try {
        if (Test-Path -LiteralPath $launcher -PathType Leaf) {
            $result.launcherAfterSha256 = Get-SMBRuntimeSha256 $launcher
        }
    }
    catch {
        $rollbackFailures.Add('launcher result hash: ' + $_.Exception.Message)
        $result.rollbackSucceeded = $false
        $result.rollbackErrors = @($rollbackFailures)
    }
    try {
        $null = Update-SMBRuntimeResultManagedState -ResultValue $result `
            -Arguments $managedStateArguments
    }
    catch {
        $rollbackFailures.Add('post-rollback state: ' + $_.Exception.Message)
        $result.rollbackSucceeded = $false
        $result.rollbackErrors = @($rollbackFailures)
    }
    try {
        Write-SMBRuntimeReport $result
    }
    catch {
        $rollbackFailures.Add('report write: ' + $_.Exception.Message)
        $result.rollbackSucceeded = $false
        $result.rollbackErrors = @($rollbackFailures)
    }
    if ($rollbackFailures.Count -gt 0) {
        throw "Setup failed: $($originalError.Message). Rollback also failed: $(@($rollbackFailures) -join '; ')"
    }
    throw $originalError
}

$result | ConvertTo-Json -Depth 12
}
finally {
    Exit-SMBRuntimeStateLock $stateLock
}
