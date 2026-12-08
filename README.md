<p align="center">
  <img src=".github/logo.png" width="180" alt="SIMBAproduz">
</p>

<h1 align="center">SMB Runtime</h1>

<p align="center">
  The Java loader behind the SIMBAproduz mods for Project Zomboid Build 42.
</p>

<p align="center">
  <img alt="Version" src="https://img.shields.io/badge/version-0.7.9-ff1b8d">
  <img alt="Game" src="https://img.shields.io/badge/Project%20Zomboid-B42-3a3a3a">
  <img alt="License" src="https://img.shields.io/badge/license-GPL--3.0-2fb4ff">
  <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3771291698"><img alt="Steam Workshop" src="https://img.shields.io/badge/Steam%20Workshop-3771291698-1b2838"></a>
</p>

---

## What it is

Project Zomboid only supports Lua mods. Some things a mod needs can't be done from Lua, so a few of my mods
also ship a small Java part. SMB Runtime is what loads that Java part into the game.

These mods need it: **SMB GORE**, **SMB BODY**, **SMB SHADOW**, **SMB Tattoo** and **SMB Manager**.
Everything else I publish is plain Lua and doesn't touch it.

> **Java mods are not sandboxed.** A Java mod runs with the same access as the game itself. Read
> [A Note on Java Mods and Modding](https://projectzomboid.com/blog/news/2026/10/a-note-on-java-mods-and-modding/)
> from The Indie Stone before you install any Java mod, this one included. This repository exists so you don't have
> to take my word for anything: the full source is here and you can rebuild every file yourself.

## What it does on your PC

1. **`INSTALL.cmd`** (in `Contents/mods/SMB_Runtime/Tools/Windows`) adds the Runtime start lines to
   `ProjectZomboid64.json` in your game folder and copies the bootstrap jar to
   `%LOCALAPPDATA%\SIMBAproduz\SMB_Runtime` (or a folder under `ProgramData` when your Windows user name has
   non-English letters), after checking its SHA-256. It keeps a backup of your original file there.
2. **When the game starts**, the bootstrap checks the Ed25519 signature of the core before loading it, and refuses
   an older core than the one it already accepted.
3. **The core** loads only Java modules signed with the same release key, and patches the game only on the game
   versions it was built for (listed in `source/Development/game-profiles.json`).
4. **`UNINSTALL.cmd`** puts your original `ProjectZomboid64.json` back. Run it before you unsubscribe.

The Runtime has **no network code**. It only reads files that are already on your PC.

## Known limits

Straight answers to the questions people asked:

- **Updates run without asking.** When I update a signed module on the Workshop, it runs the next time you open the
  game. There is no prompt yet.
- **One release key.** The public key is built into the bootstrap. There is no revocation mechanism yet.
- **The signature only proves a file came from me.** It doesn't prove the code is safe. The source below is how you
  check that.
- **Old license file.** `Contents/` is a byte-for-byte copy of the Workshop item, so it still carries the older
  SIMBAproduz Community Use License. This repository is GPL-3.0, and the next Workshop update replaces that file.

## Verify it yourself

Every binary in `Contents/` can be rebuilt from `source/` and comes out **byte-for-byte identical**:

| File in `Contents/mods/SMB_Runtime/42/media/java/` | SHA-256 | Built by |
|---|---|---|
| `core/SMB_Runtime-core.jar` | `99C3D30A09E92E40E099AC207A61DA7B320860E0CBDE39CD0166CB4C955D0BEF` | `source/Tools/Build-SMBRuntime.ps1` |
| `client/SMB_Runtime-agent.jar` (same file as the core) | `99C3D30A09E92E40E099AC207A61DA7B320860E0CBDE39CD0166CB4C955D0BEF` | `source/Tools/Build-SMBRuntime.ps1` |
| `bootstrap/SMB_Runtime-bootstrap.jar` | `E71976E5E9C41E57AD78185557BB96295DBC505D1198E7C421C536B2110C1EC5` | `source/Tools/Build-SMBRuntimeBootstrap.ps1` |
| `instrument/SMB_Runtime-instrument.dll` | `31CF7AF0696EAD5B3676AADCAA211C71A48CE7B6A0B826F71A9AEB7FCD5A7090` | `source/Tools/Build-SMBRuntimeInstrumentBridge.ps1` |
| `instrument/SMB_Runtime-instrument.jar` | `5750F47927868A1F6ED9BEF2161BC7DA799EEB13756DD651374BBBA265377E5D` | `source/Tools/Build-SMBRuntimeInstrumentBridge.ps1` |

**What you need**

- Windows with PowerShell 7
- [Microsoft Build of OpenJDK](https://learn.microsoft.com/java/openjdk/download) 25.0.4
- [Zig](https://ziglang.org/download/) 0.17.0 (only for the native bridge)
- ASM 9.9.1 (`asm`, `asm-tree`) and ASM Commons 9.8 from Maven Central. The build script checks the SHA-256 of each one.
- For the core: the `projectzomboid.jar` of each game version the core supports. The Steam build ids and SHA-256 of
  all five are in `source/Development/game-profiles.json`.

**Commands** (from the repository root)

```powershell
# Bootstrap
.\source\Tools\Build-SMBRuntimeBootstrap.ps1 -Version 0.7.0 `
  -PublicKeyBase64 'MCowBQYDK2VwAyEAD7RrtLJBNu2hs843ZJ85vhLLARQ0Ld3CnjxOb/GjpEQ=' `
  -JdkRoot '<jdk-25.0.4>' -OutputJar .\out\SMB_Runtime-bootstrap.jar -ReportPath .\out\bootstrap.json

# Native bridge (DLL + jar)
.\source\Tools\Build-SMBRuntimeInstrumentBridge.ps1 -Version 0.6.3 `
  -JdkRoot '<jdk-25.0.4>' -ZigRoot '<zig-0.17.0>' -OutputRoot .\out\bridge

# Core
.\source\Tools\Build-SMBRuntime.ps1 -Version 0.7.9 `
  -GameRoot '<Project Zomboid 42.22.2 folder>' -JdkRoot '<jdk-25.0.4>' -OutputRoot .\out\core `
  -AsmJar '<asm-9.9.1.jar>' -AsmTreeJar '<asm-tree-9.9.1.jar>' -AsmCommonsJar '<asm-commons-9.8.jar>' `
  -ProfileGameJars @('<42.20.4 jar>', '<42.21 jar>', '<42.22.2 jar>', '<42.23.0 RC1 jar>', '<42.23.0 RC2 jar>') `
  -BridgeJar .\Contents\mods\SMB_Runtime\42\media\java\instrument\SMB_Runtime-instrument.jar

# Compare
Get-FileHash .\out\SMB_Runtime-bootstrap.jar, .\out\bridge\*.dll, .\out\bridge\*.jar, .\out\core\SMB_Runtime-core.jar
```

## Release key

| | |
|---|---|
| Key id | `smb-runtime-release-1` |
| Algorithm | Ed25519 |
| Public key (X.509, Base64) | `MCowBQYDK2VwAyEAD7RrtLJBNu2hs843ZJ85vhLLARQ0Ld3CnjxOb/GjpEQ=` |
| SHA-256 of the public key | `2EE361AB5B05C88578EB826FC27DAE09AE05B7D1BF424DA0DBF39DF6676A8ADF` |

The private key never leaves my machine and is not in this repository. The signing tool is in
`source/Development/signing`; it asks for the key password when it runs and stores nothing.

## What's in each folder

```
Contents/                      exactly what the Steam Workshop delivers (same bytes)
  mods/SMB_Runtime/42/           the mod the game loads: Lua, translations and the signed Java files
  mods/SMB_Runtime/Tools/        INSTALL / UNINSTALL for Windows, and the Linux version for dedicated servers
source/
  Development/bootstrap/         the bootstrap: checks the core signature, then hands over
  Development/java/              the core: module discovery, signature checks, class patching (ASM)
  Development/instrument/        the native bridge: one C file (211 lines) plus a small jar
  Development/signing/           the release signer
  Development/tests/             tests and test fixtures
  Development/game-profiles.json the game versions the core is built for
  Tools/                         the three build scripts above
```

## License

[GPL-3.0](LICENSE). Third-party code: [ASM](https://asm.ow2.io/) (BSD-3-Clause), see
`source/Development/THIRD-PARTY-NOTICES.md`.

---

<p align="center">
  Made by <a href="https://simbaproduz.com">SIMBAproduz</a>
</p>
