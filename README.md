<p align="center">
  <img src=".github/logo.png" width="180" alt="SIMBAproduz">
</p>

<h1 align="center">SMB Runtime</h1>

<p align="center">
  Discontinued. The SIMBAproduz mods for Project Zomboid Build 42 now load their Java part through ZombieBuddy.
</p>

<p align="center">
  <img alt="Version" src="https://img.shields.io/badge/version-0.8.0-ff1b8d">
  <img alt="Status" src="https://img.shields.io/badge/status-discontinued-8a8a8a">
  <img alt="Game" src="https://img.shields.io/badge/Project%20Zomboid-B42-3a3a3a">
  <img alt="License" src="https://img.shields.io/badge/license-GPL--3.0-2fb4ff">
  <a href="https://steamcommunity.com/sharedfiles/filedetails/?id=3771291698"><img alt="Steam Workshop" src="https://img.shields.io/badge/Steam%20Workshop-3771291698-1b2838"></a>
</p>

---

## What happened

SMB Runtime was the Java loader behind seven of my mods: SMB SHADOW, SMB Tattoo, SMB BODY, SMB GORE, SMB Manager,
SMB SIDE B and SMB DREAD. In December 2026 people pointed out real problems with it: the code was closed, signed
updates ran without asking the player, and everything rested on one key with no way to revoke it. Opening the code
fixed only the first one.

So I stopped. Those seven mods now load their Java part through
[ZombieBuddy](https://steamcommunity.com/sharedfiles/filedetails/?id=3619862853), the open loader the community
already uses, which asks the player to approve each mod's Java before it runs. SMB Runtime is no longer needed by any
of them.

Where the code is:

- **Open on GitHub:** SMB SHADOW, SMB Tattoo, SMB BODY, SMB GORE and SMB Manager.
- **Not open yet:** SMB SIDE B and SMB DREAD (both unlisted on the Workshop). They left SMB Runtime too, but their
  code has not been opened.

Version 0.8.0 is the last one. It has **no Java code at all**. It only keeps the tools that remove SMB Runtime from your
game and a short notice on the main menu that explains how.

## Remove it

Your saves are not affected.

**Windows players**

1. Close Project Zomboid.
2. In the SMB Runtime folder that Steam downloaded, open `Tools\Windows` and double-click `UNINSTALL.cmd`:
   `...\steamapps\workshop\content\108600\3771291698\mods\SMB_Runtime\Tools\Windows\UNINSTALL.cmd`.
   The notice on the main menu shows the exact folder and has a button that opens it.
3. Wait for `[OK]`. Only the lines SMB Runtime added to `ProjectZomboid64.json` are removed; everything else in it
   stays, including changes made after the setup by a game update, another mod or you. If nothing changed since the
   setup, you get your original file back byte for byte. The start files in `%LOCALAPPDATA%\SIMBAproduz\SMB_Runtime`
   are gone. What stays there is only backup copies of your old
   `ProjectZomboid64.json`; you can delete that folder now if you want.
4. Unsubscribe from SMB Runtime on Steam.

**Dedicated servers** (stop the server first)

- Windows: `UNINSTALL.cmd -Target Dedicated` from `Tools\Windows` (add `-GameRoot "<server folder>"` if needed).
- Linux: `bash UNINSTALL.sh.txt --game-root /path/to/server` from `Tools/Linux`.
- Then remove `SMB_Runtime` from `Mods=` and `3771291698` from `WorkshopItems=`.

## If you unsubscribe without running UNINSTALL

The game still opens. Setup never pointed the game at the Workshop folder: it copied a small start file to
`%LOCALAPPDATA%\SIMBAproduz\SMB_Runtime\bootstrap` (or `C:\ProgramData\SIMBAproduz-SMB_Runtime-<id>\bootstrap` when the
Windows user name has accented letters) and the start lines in `ProjectZomboid64.json` point at that copy. When the
Runtime files are gone, the copy finds nothing to load and the game starts normally.

The start lines stay in `ProjectZomboid64.json` until you remove them. To do that, subscribe again, run `UNINSTALL.cmd`
and unsubscribe. **Do not delete that `SIMBAproduz` folder by hand while the lines are still there**: without the copy,
Java refuses to start and the game closes right away.

This was tested before release on Build 42.22.2, with the game's own Java, with the real Steam launcher and with a
full game start up to the world: version 0.8.0 in place of the Workshop item, and the Workshop item missing entirely,
both start the game, for players and for Windows dedicated servers. A Linux server uses the same start file and the
same Java code; it was not tested on a Linux machine.

## What 0.8.0 contains

```
Contents/mods/SMB_Runtime/
  42/mod.info, icon, poster, preview
  42/media/lua/client/SMB_RuntimeClient.lua   the main menu notice (once per game start)
  42/media/lua/server/SMB_RuntimeServer.lua   one line in the server console with the removal steps
  42/media/lua/shared/Translate/<19 languages> the notice text
  Tools/Windows/UNINSTALL.cmd                  removal for Windows players and Windows servers
  Tools/Windows/Remove-SMBRuntime.ps1          the script UNINSTALL.cmd runs
  Tools/Linux/UNINSTALL.sh.txt                 removal for Linux servers
  Tools/Linux/Remove-SMBRuntime.sh.txt         the script UNINSTALL.sh.txt runs
  Tools/Windows/LEIA-ME - README.txt           the steps for players and Windows servers (English and Portuguese)
  Tools/Linux/LEIA-ME - README.txt             the steps for Linux servers (English and Portuguese)
  LICENSES/GPL-3.0.txt
  common/media/lua/shared/SMB_RuntimeCommon.lua
```

The two removal scripts are the 0.7.9 setup scripts (`Install-SMBRuntime.ps1` and `Install-SMBRuntime.sh.txt`),
renamed to `Remove-SMBRuntime` and limited to removal: they only accept `Uninstall` and `Status` (and `Audit` on
Windows), and refuse `Install` and `Repair` with "SMB Runtime is discontinued; nothing to install". The setup code
that is still inside them can no longer be reached. The Windows one also has these changes:

- `UNINSTALL.cmd` still recognizes your setup now that the Runtime's own files are gone from the Workshop item.
- It removes only the lines SMB Runtime added and keeps the rest of the current `ProjectZomboid64.json`. The 0.7.9
  removal could also drop the `-Doshi.util.wmi.timeout=5000` line when the file had changed after the setup, even if
  that line came from somewhere else. The setup's backup copy is used only when it has exactly the same content as
  the current file without the Runtime lines, or when the current file cannot be read at all.

## The code that ran until 0.7.9

`source/` is the full source of the last Java version (0.7.9): the bootstrap, the core, the native bridge, the release
signer, the tests and the build scripts. It stays here so anyone can check what ran on their PC. The binaries it
rebuilds byte for byte are in the previous commit (`SMB Runtime 0.7.9`), with the hashes and build commands in that
commit's README.

| File (0.7.9) | SHA-256 |
|---|---|
| `core/SMB_Runtime-core.jar` and `client/SMB_Runtime-agent.jar` | `99C3D30A09E92E40E099AC207A61DA7B320860E0CBDE39CD0166CB4C955D0BEF` |
| `bootstrap/SMB_Runtime-bootstrap.jar` | `E71976E5E9C41E57AD78185557BB96295DBC505D1198E7C421C536B2110C1EC5` |
| `instrument/SMB_Runtime-instrument.dll` | `31CF7AF0696EAD5B3676AADCAA211C71A48CE7B6A0B826F71A9AEB7FCD5A7090` |
| `instrument/SMB_Runtime-instrument.jar` | `5750F47927868A1F6ED9BEF2161BC7DA799EEB13756DD651374BBBA265377E5D` |

The release key (`smb-runtime-release-1`, Ed25519, public key
`MCowBQYDK2VwAyEAD7RrtLJBNu2hs843ZJ85vhLLARQ0Ld3CnjxOb/GjpEQ=`) signs nothing anymore. No new core or module will
ever be published for SMB Runtime.

## What's in each folder

```
Contents/      exactly what the Steam Workshop delivers for 0.8.0
source/        the source of the last Java version (0.7.9), kept for audit
```

## License

[GPL-3.0](LICENSE). Third-party code in `source/`: [ASM](https://asm.ow2.io/) (BSD-3-Clause), see
`source/Development/THIRD-PARTY-NOTICES.md`.

The SIMBAproduz Community Use License that came with older versions (and is still in the 0.7.9 commit) was withdrawn.
Everything here is GPL-3.0.

---

<p align="center">
  Made by <a href="https://simbaproduz.com">SIMBAproduz</a>
</p>
