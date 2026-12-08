# Third-party notices

The distributable SMB Runtime agent embeds ASM `9.9.1` under the private
`com.simbaproduz.smbruntime.internal.asm` namespace, so the player needs no
separate Java library and another agent cannot replace it through classpath
precedence. ASM is maintained by the OW2 consortium and distributed under its
BSD-3-Clause license. ASM Commons `9.8` is used only by the build-time namespace
relocator and is not shipped. The build pins every input JAR hash and records
them in its evidence manifest.

The exact BSD text reproduced from the ASM 9.9.1 source distribution is
versioned at `Development/licenses/ASM-BSD-3-Clause.txt` and shipped in every
public payload at `Contents/mods/SMB_Runtime/LICENSES/ASM-BSD-3-Clause.txt`.

SMB Runtime does not include ZombieBuddy and does not load third-party mod JARs.
