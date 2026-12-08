param(
    [string]$JdkRoot = '',
    [string]$ZigRoot = '',
    [string]$OutputRoot = '',
    [string]$Version = '0.6.3'
)

# Builds the optional SMB Runtime instrumentation bridge: the Java premain
# JAR and the Windows agent library. Each artifact is built twice from clean
# state and must come out byte for byte the same.

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$expectedZigVersion = '0.17.0'
$jarName = 'SMB_Runtime-instrument.jar'
$dllName = 'SMB_Runtime-instrument.dll'
$bridgeClass = 'com.simbaproduz.smbruntime.instrument.SMBRuntimeInstrumentBridge'

function Get-Sha256 {
    param([Parameter(Mandatory = $true)][string]$Path)
    return (Get-FileHash -Algorithm SHA256 -LiteralPath $Path).Hash
}

function Reset-Directory {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Parent
    )
    $full = [IO.Path]::GetFullPath($Path)
    $parentFull = [IO.Path]::GetFullPath($Parent).TrimEnd('\')
    if (-not $full.StartsWith($parentFull + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw "Scratch path escaped output root: $full"
    }
    if (Test-Path -LiteralPath $full) {
        $item = Get-Item -LiteralPath $full -Force
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Scratch path cannot be a reparse point: $full"
        }
        Remove-Item -LiteralPath $full -Recurse -Force
    }
    [IO.Directory]::CreateDirectory($full) | Out-Null
    return $full
}

function Get-PeSummary {
    param([Parameter(Mandatory = $true)][string]$Path)
    $bytes = [IO.File]::ReadAllBytes($Path)
    $pe = [BitConverter]::ToInt32($bytes, 0x3C)
    if ([BitConverter]::ToUInt32($bytes, $pe) -ne 0x00004550) {
        throw "Not a PE file: $Path"
    }
    $machine = [BitConverter]::ToUInt16($bytes, $pe + 4)
    $sectionCount = [BitConverter]::ToUInt16($bytes, $pe + 6)
    $optionalSize = [BitConverter]::ToUInt16($bytes, $pe + 20)
    $optional = $pe + 24
    if ([BitConverter]::ToUInt16($bytes, $optional) -ne 0x20B) {
        throw "Expected a PE32+ image: $Path"
    }
    $directories = $optional + 112
    $sections = @()
    for ($index = 0; $index -lt $sectionCount; $index++) {
        $base = $optional + $optionalSize + $index * 40
        $sections += [pscustomobject]@{
            Name = [Text.Encoding]::ASCII.GetString($bytes, $base, 8).TrimEnd([char]0)
            VirtualSize = [BitConverter]::ToUInt32($bytes, $base + 8)
            VirtualAddress = [BitConverter]::ToUInt32($bytes, $base + 12)
            RawSize = [BitConverter]::ToUInt32($bytes, $base + 16)
            RawPointer = [BitConverter]::ToUInt32($bytes, $base + 20)
        }
    }
    $toOffset = {
        param([uint32]$Rva)
        foreach ($section in $sections) {
            $span = [Math]::Max($section.VirtualSize, $section.RawSize)
            if ($Rva -ge $section.VirtualAddress -and $Rva -lt $section.VirtualAddress + $span) {
                return [int]($Rva - $section.VirtualAddress + $section.RawPointer)
            }
        }
        throw "RVA outside sections: $Rva"
    }
    $readName = {
        param([int]$Offset)
        $end = [Array]::IndexOf($bytes, [byte]0, $Offset)
        return [Text.Encoding]::ASCII.GetString($bytes, $Offset, $end - $Offset)
    }
    $imports = @()
    $importRva = [BitConverter]::ToUInt32($bytes, $directories + 8)
    if ($importRva -ne 0) {
        $descriptor = & $toOffset $importRva
        while ($true) {
            $nameRva = [BitConverter]::ToUInt32($bytes, $descriptor + 12)
            $firstThunk = [BitConverter]::ToUInt32($bytes, $descriptor + 16)
            if ($nameRva -eq 0 -and $firstThunk -eq 0) { break }
            $imports += & $readName (& $toOffset $nameRva)
            $descriptor += 20
        }
    }
    $exports = @()
    $exportRva = [BitConverter]::ToUInt32($bytes, $directories)
    if ($exportRva -ne 0) {
        $export = & $toOffset $exportRva
        $nameCount = [BitConverter]::ToUInt32($bytes, $export + 24)
        $namesRva = [BitConverter]::ToUInt32($bytes, $export + 32)
        $namesOffset = & $toOffset $namesRva
        for ($index = 0; $index -lt $nameCount; $index++) {
            $exports += & $readName (& $toOffset ([BitConverter]::ToUInt32($bytes, $namesOffset + 4 * $index)))
        }
    }
    return [ordered]@{
        machine = ('0x{0:X4}' -f $machine)
        sections = @($sections | ForEach-Object Name)
        imports = @($imports)
        exports = @($exports)
    }
}

$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if ([string]::IsNullOrWhiteSpace($JdkRoot)) {
    $JdkRoot = 'C:\Program Files\Microsoft\jdk-25.0.4.7-hotspot'
}
if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
    $OutputRoot = Join-Path $projectRoot '..\build\instrument'
}
if ($Version -cnotmatch '^[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}$') {
    throw "Invalid Runtime version: $Version"
}
$outputFull = [IO.Path]::GetFullPath($OutputRoot)
[IO.Directory]::CreateDirectory($outputFull) | Out-Null
$buildRoot = Reset-Directory -Path (Join-Path $outputFull '.build') -Parent $outputFull

$javac = Join-Path $JdkRoot 'bin\javac.exe'
$java = Join-Path $JdkRoot 'bin\java.exe'
$jarTool = Join-Path $JdkRoot 'bin\jar.exe'
$zig = Join-Path $ZigRoot 'zig.exe'
$zigInclude = Join-Path $ZigRoot 'lib\libc\include\any-windows-any'
$bridgeRoot = Join-Path $projectRoot 'Development\instrument'
$javaSource = Join-Path $bridgeRoot 'java\com\simbaproduz\smbruntime\instrument\SMBRuntimeInstrumentBridge.java'
$nativeSource = Join-Path $bridgeRoot 'native\smb_runtime_instrument.c'
foreach ($required in @($javac, $java, $jarTool, $zig, $zigInclude, $javaSource, $nativeSource)) {
    if (-not (Test-Path -LiteralPath $required)) {
        throw "Required bridge build input missing: $required"
    }
}
$zigVersion = (& $zig version | Out-String).Trim()
if ($zigVersion -cne $expectedZigVersion) {
    throw "Unexpected Zig version: $zigVersion (expected $expectedZigVersion)"
}

function New-BridgeJar {
    param([Parameter(Mandatory = $true)][string]$Label)
    $root = Join-Path $buildRoot $Label
    $classes = Join-Path $root 'classes'
    [IO.Directory]::CreateDirectory($classes) | Out-Null
    & $javac -encoding UTF-8 --release 25 -Xlint:all -Werror -d $classes $javaSource
    if ($LASTEXITCODE -ne 0) {
        throw "Bridge compilation failed: $LASTEXITCODE"
    }
    $manifest = Join-Path $root 'MANIFEST.MF'
    $manifestText = @"
Manifest-Version: 1.0
Premain-Class: $bridgeClass
Can-Redefine-Classes: true
Can-Retransform-Classes: true
Implementation-Title: SMB Runtime instrument bridge
Implementation-Version: $Version
Implementation-Vendor-Id: com.simbaproduz

"@
    [IO.File]::WriteAllText($manifest, $manifestText, [Text.UTF8Encoding]::new($false))
    $jar = Join-Path $root $jarName
    & $jarTool --create --file $jar --date=2000-01-01T00:00:00Z --manifest $manifest -C $classes .
    if ($LASTEXITCODE -ne 0) {
        throw "Bridge packaging failed: $LASTEXITCODE"
    }
    return $jar
}

function New-BridgeDll {
    param([Parameter(Mandatory = $true)][string]$Label)
    $root = Join-Path $buildRoot $Label
    [IO.Directory]::CreateDirectory($root) | Out-Null
    $dll = Join-Path $root $dllName
    $previousLocal = $env:ZIG_LOCAL_CACHE_DIR
    $previousGlobal = $env:ZIG_GLOBAL_CACHE_DIR
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        # A fresh cache per build: the second build must not reuse the first.
        $env:ZIG_LOCAL_CACHE_DIR = Join-Path $root 'zig-cache-local'
        $env:ZIG_GLOBAL_CACHE_DIR = Join-Path $root 'zig-cache-global'
        $output = & $zig cc -target x86_64-windows-gnu -shared -Os -nostdlib `
            -ffreestanding -fno-stack-protector -mno-stack-arg-probe -s `
            -Wall -Wextra -Werror -isystem $zigInclude `
            '-Wl,--entry=DllMainCRTStartup' -o $dll $nativeSource -lkernel32 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "Bridge native build failed: $($output -join "`n")"
        }
    } finally {
        $ErrorActionPreference = $previousPreference
        $env:ZIG_LOCAL_CACHE_DIR = $previousLocal
        $env:ZIG_GLOBAL_CACHE_DIR = $previousGlobal
    }
    foreach ($cache in @('zig-cache-local', 'zig-cache-global')) {
        Remove-Item -LiteralPath (Join-Path $root $cache) -Recurse -Force
    }
    return $dll
}

$jarPrimary = New-BridgeJar -Label 'jar-primary'
$jarRepro = New-BridgeJar -Label 'jar-repro'
$dllPrimary = New-BridgeDll -Label 'dll-primary'
$dllRepro = New-BridgeDll -Label 'dll-repro'
$jarHash = Get-Sha256 -Path $jarPrimary
$dllHash = Get-Sha256 -Path $dllPrimary
if ($jarHash -cne (Get-Sha256 -Path $jarRepro)) {
    throw 'Bridge JAR build is not reproducible.'
}
if ($dllHash -cne (Get-Sha256 -Path $dllRepro)) {
    throw 'Bridge DLL build is not reproducible.'
}

$entries = @(& $jarTool --list --file $jarPrimary)
$classEntries = @($entries | Where-Object { $_.EndsWith('.class') })
if (($classEntries -join ',') -cne 'com/simbaproduz/smbruntime/instrument/SMBRuntimeInstrumentBridge.class') {
    throw "Unexpected bridge JAR classes: $($classEntries -join ',')"
}
$pe = Get-PeSummary -Path $dllPrimary
if ((@($pe.imports) -join ',') -cne 'KERNEL32.dll') {
    throw "Bridge DLL must import only KERNEL32: $(@($pe.imports) -join ',')"
}
if ((@($pe.exports) -join ',') -cne 'Agent_OnLoad') {
    throw "Bridge DLL must export only Agent_OnLoad: $(@($pe.exports) -join ',')"
}
$dllBytes = [IO.File]::ReadAllBytes($dllPrimary)
$dllText = [Text.Encoding]::ASCII.GetString($dllBytes)
foreach ($leak in @('SIMBA\ZOMBOID', 'staging', 'Users\')) {
    if ($dllText.Contains($leak)) {
        throw "Bridge DLL embeds a build path fragment: $leak"
    }
}

$previousPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $javaVersion = ((& $java -version 2>&1) | ForEach-Object { "$_" }) -join "`n"
} finally {
    $ErrorActionPreference = $previousPreference
}
$jarOut = Join-Path $outputFull $jarName
$dllOut = Join-Path $outputFull $dllName
Copy-Item -LiteralPath $jarPrimary -Destination $jarOut -Force
Copy-Item -LiteralPath $dllPrimary -Destination $dllOut -Force
$evidence = [ordered]@{
    schema = 'smb-runtime-instrument-bridge-build-v1'
    pass = $true
    version = $Version
    jar = [ordered]@{
        path = $jarOut
        sha256 = $jarHash
        bytes = (Get-Item -LiteralPath $jarOut).Length
        entries = $entries
        reproduciblePass = $true
    }
    dll = [ordered]@{
        path = $dllOut
        sha256 = $dllHash
        bytes = (Get-Item -LiteralPath $dllOut).Length
        pe = $pe
        reproduciblePass = $true
    }
    sources = [ordered]@{
        java = [ordered]@{ path = $javaSource; sha256 = Get-Sha256 -Path $javaSource }
        native = [ordered]@{ path = $nativeSource; sha256 = Get-Sha256 -Path $nativeSource }
    }
    toolchain = [ordered]@{
        zig = $zigVersion
        zigExeSha256 = Get-Sha256 -Path $zig
        java = $javaVersion.Trim()
    }
}
$evidence | ConvertTo-Json -Depth 6 | Set-Content -Encoding UTF8 -LiteralPath (Join-Path $outputFull 'build-evidence.json')
Write-Output "SMB_RUNTIME_INSTRUMENT_BRIDGE_BUILD_PASS jar=$jarHash dll=$dllHash"
