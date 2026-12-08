# SMB Runtime Module Contract

This document defines the signed module contract understood by the candidate
bootstrap and generic core. Manifest schema v1 and `moduleProtocol: 1` are
retained only so the bootstrap can roll back to a previously published core.
The generic candidate core accepts only schema v2, v3 or v4 with
`moduleProtocol: 2`. Every migrated or new SMB leaf must use protocol 2.

## Dependency rule

`SMB Runtime` is a generic, first-party host. It must never compile against,
import, package or directly activate a leaf implementation such as
`SMB_Tattoo` or `SMB_TreeScale`. Existing stable compatibility globals may
remain while clients migrate, but no new product-specific registry or
activation global is permitted.

The only permitted dependency direction is:

```text
leaf mod -> SMB Runtime public module API -> generic Runtime services
```

Each leaf owns its Java module, its signed descriptor, its activation Lua and
its product tests. Adding or updating a leaf must not require rebuilding the
Runtime or revalidating unrelated leaf products.

The Runtime may know a leaf only through a verified descriptor supplied at
startup. It does not contain a hard-coded list of module IDs, entrypoints,
capabilities or transform targets.

## Package layout

Every Java-backed SMB mod carries this directory inside its own Workshop item:

```text
42/media/java/smb-runtime-module/
  SMB_Runtime-module.jar
  module-manifest.json
  module-manifest.sig
```

The stable Runtime bootstrap scans only bounded, configured Workshop and local
mod roots for that exact layout. It does not load arbitrary JARs. Since 0.6.3
a leaf whose signed manifest carries `jvm.instrumentation` may receive JVM
instrumentation (see "Optional instrumentation"); whatever that leaf then
loads is the responsibility of the leaf and of the manifests it verifies.

## Signed manifest: schema v1 (rollback only)

`module-manifest.json` is UTF-8 JSON with exactly these fields. The field set
is closed: missing or additional fields reject the module.

```json
{
  "schema": "smb-runtime-module-manifest-v1",
  "productId": "com.simbaproduz.smb-runtime-module",
  "keyId": "smb-runtime-release-1",
  "moduleId": "com.simbaproduz.example",
  "modId": "SMB_Example",
  "moduleVersion": "1.0.0",
  "moduleProtocol": 1,
  "runtimeProtocolMin": 2,
  "runtimeProtocolMax": 2,
  "gameBuild": "42.19.0",
  "gameJarSha256": "64 uppercase hexadecimal characters",
  "moduleJarSha256": "64 uppercase hexadecimal characters",
  "entrypoint": "com.simbaproduz.example.ExampleRuntimeModule",
  "modes": ["client"],
  "capabilities": ["example.capability"],
  "targets": ["zombie/example/Renderer"]
}
```

The detached signature is Ed25519 over the exact manifest bytes and uses the
same embedded SMB release trust root as the Runtime core. An invalid,
incompatible, duplicated or conflicting module is skipped in isolation.

Schema v1 has exact-transform semantics. Its `gameBuild` and
`gameJarSha256` must equal the verified core manifest. Existing v1 modules are
read unchanged only when the bootstrap selects a previously published core
that implements protocol 1. The generic candidate core does not activate
them. A leaf migrated to the generic core must be packaged as protocol 2.

## Signed manifest: schema v2

Schema v2 separates the module manifest shape from the dispatcher protocol.
For a protocol 2 leaf, the bootstrap preserves every lifecycle field in the
closed descriptor consumed by the core:

```text
v2 <TAB> moduleId <TAB> modId <TAB> moduleVersion <TAB> moduleProtocol
   <TAB> entrypoint <TAB> compatibilityMode <TAB> comma-separated modes
   <TAB> comma-separated capabilities <TAB> comma-separated targets
```

The common v2 fields are:

```json
{
  "schema": "smb-runtime-module-manifest-v2",
  "productId": "com.simbaproduz.smb-runtime-module",
  "keyId": "smb-runtime-release-1",
  "moduleId": "com.simbaproduz.example",
  "modId": "SMB_Example",
  "moduleVersion": "1.0.0",
  "moduleProtocol": 2,
  "runtimeProtocolMin": 2,
  "runtimeProtocolMax": 2,
  "compatibilityMode": "transform",
  "requiredCapabilities": ["example.capability"],
  "moduleJarSha256": "64 uppercase hexadecimal characters",
  "entrypoint": "com.simbaproduz.example.ExampleRuntimeModule",
  "modes": ["client", "server"],
  "capabilities": ["example.capability"],
  "targets": ["zombie/example/Renderer"]
}
```

The exact key set is conditional:

- `transform` adds `gameBuild` and `gameJarSha256` to the common fields.
  The values must match the verified core manifest, and `targets` must contain
  at least one class. This is the mode for modules that transform or otherwise
  bind to a particular game profile.
- `runtime-abi` uses only the common fields above. It must not contain
  `gameBuild` or `gameJarSha256`, and `targets` must be empty. This mode is
  intended for a module that relies only on the stable SMB Runtime API; it
  does not make a module that imports `zombie.*` classes magically
  game-independent. Such a module still owns and must enforce its own
  compatibility checks.

`requiredCapabilities` is a list of zero to 64 capability IDs. Every
required ID must be present in the signed core manifest. A module's
`capabilities` list remains its advertised surface and must contain at least
one ID. IDs and targets are unique, and all list and identity limits are
validated before the JAR is opened.

Schema v2 is signed exactly like v1. The bootstrap verifies the detached
signature before parsing, rejects unknown, duplicate or missing fields,
checks the module JAR hash and entrypoint, and skips a failed module without
disabling the core or other valid modules. Protocol 1 remains client-only.
Protocol 2 may declare `client`, `server` or both; the host selects only the
current process mode and must not load the other entry path.

## Signed manifest: schema v3 (game profiles)

Schema v3 is read only by bootstrap 0.6.0 and later. It lets one signed
module serve several certified game builds without duplicating the mod.

A v3 manifest normally ships as a sidecar next to the v2 primary:

```text
42/media/java/smb-runtime-module/
  SMB_Runtime-module.jar
  module-manifest.json        v2, pinned to one build, read by bootstraps 0.5.x
  module-manifest.sig
  module-manifest-v3.json     v3, every certified build, read by 0.6.0+
  module-manifest-v3.sig
```

The v3 key set equals the v2 key set with one change: a `transform` manifest
declares `gameProfiles` instead of `gameBuild` and `gameJarSha256`.

```json
"gameProfiles": [
  { "gameBuild": "42.20.4", "gameJarSha256": "64 uppercase hex" },
  { "gameBuild": "42.21", "gameJarSha256": "64 uppercase hex" }
]
```

`gameProfiles` holds 1 to 16 objects with exactly those two keys and unique
hashes. `runtime-abi` v3 manifests have no game fields. `moduleProtocol` must
be 2.

Sidecar rules, checked after both signatures verify:

- the v3 pair must be complete; a manifest without its signature, or the
  reverse, fails with `module_manifest_v3_incomplete`;
- a v2 sidecar and a v3 sidecar together fail with
  `module_manifest_sidecar_conflict`;
- the primary must be a v2 protocol 2 manifest, and `keyId`, `moduleId`,
  `modId`, `moduleVersion`, `moduleJarSha256`, `entrypoint` and
  `compatibilityMode` must match exactly, otherwise
  `module_v3_identity_mismatch`;
- an invalid v3 sidecar never falls back to the primary.

A module that no longer needs to support bootstraps 0.5.x may ship a v3
manifest as its only `module-manifest.json`.

## Signed manifest: schema v4 (target classes, 0.7.0)

Schema v4 is read only by bootstrap 0.7.0 and later. A `transform` module is
bound to the exact bytes of every game class it transforms, not to a whole
game JAR: a hotfix that leaves those classes untouched keeps the module, and
one signed module serves every build whose target classes are listed.

```text
42/media/java/smb-runtime-module/
  SMB_Runtime-module.jar
  module-manifest.json        v2, pinned to one build, read by bootstraps 0.5.x
  module-manifest.sig
  module-manifest-v3.json     optional, v3 profiles, read by 0.6.x
  module-manifest-v3.sig
  module-manifest-v4.json     v4, target class bytes, read by 0.7.0+
  module-manifest-v4.sig
```

The v4 key set equals the v3 key set with `targetClasses` in place of
`gameProfiles`. Only `compatibilityMode: transform` is valid in v4
(`module_v4_transform_required`), with at least one target.

```json
"targetClasses": [
  { "class": "zombie/ui/Clock", "sha256": ["64 uppercase hex", "..."] }
]
```

`targetClasses` has exactly one object per entry of `targets`, each with
exactly `class` and `sha256`; `sha256` lists 1 to 8 unique SHA-256 digests
of that class file in the supported game JARs. `New-SMBRuntimeModulePackage`
writes the sidecar with `-TargetClassJars` (one game JAR per supported build).

Rules, checked after both signatures verify:

- the v4 pair must be complete (`module_manifest_v4_incomplete`);
- a v2 twin sidecar and a v4 sidecar together fail with
  `module_manifest_sidecar_conflict`; a v3 sidecar may stay for bootstraps
  0.6.x, and bootstrap 0.7.0 uses the v4 one;
- the primary must be a v2 protocol 2 manifest, and `keyId`, `moduleId`,
  `modId`, `moduleVersion`, `moduleJarSha256`, `entrypoint`,
  `compatibilityMode`, `modes`, `capabilities` and `targets` must match,
  otherwise `module_v4_identity_mismatch`;
- the game may be `certified` or `structural`; every target class is read
  from the running game JAR and its digest must be listed, otherwise the
  module is skipped with `module_target_class_incompatible` and the event
  `bootstrap_module_target_class_unlisted` names the class. Other modules
  and the game continue.

### Effective class source (core 0.7.1)

The JVM defines a game class from the first class path entry that holds it.
A performance mod may put its own copy of a game class ahead of the game JAR
(a directory or a JAR earlier on the class path). Since core 0.7.1 the host
transforms the bytes the JVM will really define, on both routes (the
instrumentation route of bootstrap 0.7.0 and the class loader route of
bootstrap 0.6.x):

- before preflight, the host reads each target from the first class path
  entry that has it (relative entries against `user.dir`); when those bytes
  equal the game JAR entry, nothing changes;
- other bytes are a transform input only when the owning module's own
  `module-manifest-v4.json` lists their SHA-256 for that class. The host reads
  that sidecar next to the loaded module JAR (found by the entry point's code
  source), verifies `module-manifest-v4.sig` with the release key of the
  running bootstrap, and requires `schema`, `moduleId` and `moduleJarSha256`
  to be those of the loaded module. A bootstrap 0.6.x does not read v4, so the
  host's own check is what applies there;
- accepted bytes produce `module_v2_target_source_accepted` (module, class,
  digest, source); the preflight transforms exactly those bytes and, at load,
  the JVM must hand over the same bytes, otherwise `runtime_input_mismatch`
  disables that module as before;
- unlisted bytes, or any sidecar that is absent, incomplete, badly signed or
  bound to another module, leave the game JAR as the only accepted source:
  the event `module_v2_target_source_unlisted` names the class, digest, source
  and the sidecar verdict (`v4`), only that module fails its preflight with
  state `rejected_target_source_unlisted`, and other modules and the game
  continue;
- on a target shared through a chain (`modules.chain.v1`) each owner judges
  the same bytes against its own v4: an owner that did not list them fails
  alone as above and is never handed those bytes, the owners that listed them
  are proven and composed on them, and the target leaves the input map only
  when no owner lists the copy. The outcome does not depend on module order.

A module that supports such a copy lists its digest next to the game JAR
digests of that class in `targetClasses`, and signs the v4 again.

### Candidate inputs (core 0.7.9)

Since core 0.7.9 a target class has a list of candidate inputs instead of one
predicted input, because the bytes the JVM defines may come from another mod:

- the first class path copy (the game JAR entry in a normal install, kind
  `GAME`, taken by every owner as before);
- the file in the directory named by `smb.runtime.agentClassRoot`;
- the file in the `overrides` directory of every startup agent that is
  already loaded (a class of its JAR is defined by the system loader) and sits
  in the arrangement `<root>/agent/<name>.jar` with `<root>/overrides/` beside
  it. This is how PZ Optimization installs itself since Build 42.22.1. No hash
  of the agent is pinned (0.7.8 pinned one exact agent and one exact
  CoopMaster); the arrangement only says where to read.

The preflight proves every module on every candidate it takes, and composes a
chain per candidate. A module is all or nothing: one that does not take every
known candidate of every target is refused in preflight, before any of its
classes is defined (`rejected_target_source_unlisted`, or
`rejected_target_point_missing` when its structural point is missing, or
`rejected_target_conflict` when it cannot follow in a chain on a copy), with
the class in the notice. A module that stopped only when the other copy was
defined would leave its classes half patched: a member it added to one class
and reads from another would be missing (`NoSuchFieldError`, the game closes).
The candidate is refused even when that copy may never arrive (a PZ
Optimization made for another build runs the game's own classes): a false
notice is accepted, a crash is not. When the class is defined, exact byte
equality picks the candidate and its output; bytes that are no candidate
disable every active owner as `rejected_runtime_input_mismatch`, as before.
That last case, a source nobody could know at startup, still disables the
owners while the game runs, so a patch that adds a member in one class and
reads it from another stays exposed to it.

A non-game candidate is taken by a module when its signed sidecar lists the
SHA-256 for that class (as since 0.7.1), or when the class is marked
`structural` in the v5 sidecar and the module's own transform applies to those
bytes in preflight. A structural candidate the transform refuses (the point is
missing) is dropped for that module only (event `target_input_refused`,
reason `structural_point_missing`); the module is refused as
`rejected_target_point_missing` when that candidate is known (see the all or
nothing rule above). A failure on bytes the module signed still rejects it
(`rejected_preflight`). A module without v5 behaves as with core 0.7.8: it runs
only where every known candidate is one it listed. Its partners in other
chains are composed without it from the start. When an owner still stops while
the game runs (unforeseen bytes), a partner that has to stop with it is
named with the shared class where it was cut, and a chain on a class the JVM
already defined keeps its partners active.

### Targets loaded before the Runtime (core 0.7.9)

A performance agent may load game classes in its own premain (PZ Optimization
52286a9f loads `FBORenderCell`, `IsoObject` and `IsoGridSquare` to define
nested classes of its own). Those classes never pass the definition hook.
When the JVM can retransform them (the Windows bridge declares
`Can-Retransform-Classes: true`), their owners stay prepared, and right after
activation, before the game's main class runs, each class is retransformed
once:

- the JVM hands the bytes the class was defined with, or, when no
  retransforming agent kept them, a class file rebuilt from memory. Exact
  bytes pick the candidate; otherwise the one candidate with the same class
  header, fields, method flags and symbolic code (constant pool layout
  ignored) stands for it (event `target_loaded_input_matched`);
- the output must change method bodies only. An output that changes class
  flags, superclass, interfaces, a field or method, a signature or modifier, or
  nest and record attributes is refused before the JVM sees it (event
  `target_retransform_refused`, `shape_changed:<what>`), and a refusal by the
  JVM is handled the same way: every active owner is disabled as
  `rejected_target_already_loaded`;
- without retransformation support the owners are refused as before, with
  one exception: the server the game starts for its Host button. That
  server runs the Runtime from the bootstrap agent, which cannot
  retransform, and the performance agent goes in front of it as on the
  client. When the client accepted the instrumentation bridge, the core
  hands the hosted server the same bridge JAR (digest pinned) right after
  the bootstrap and `-Dsmb.runtime.lateTargets=bridge`. The owners of a class
  loaded before the Runtime then wait for the bridge, whose premain runs
  right after the bootstrap's and still before the game: its
  instrumentation retransforms them (`module_v2_late_targets_bridge`,
  `module_v2_target_retransformed`). If the bridge is refused, or never runs
  before the server's main class `zombie.network.GameServer` loads, the
  owners are refused as `rejected_target_already_loaded` with the reason
  (`bridge_<refusal>`, `bridge_absent`). A dedicated server keeps its
  `-javaagent` route unchanged.

### Signed sidecar: schema v5 (structural marks, core 0.7.9)

```text
42/media/java/smb-runtime-module/
  module-manifest-v4.json     v4, still required, read by bootstrap 0.7.0+
  module-manifest-v4.sig
  module-manifest-v5.json     v5, structural marks, read by core 0.7.9+
  module-manifest-v5.sig
```

The v5 is the v4 object with `"schema": "smb-runtime-module-manifest-v5"`
and an optional `"structural": true` on the chosen `targetClasses` entries:

```json
"targetClasses": [
  { "class": "zombie/iso/IsoChunk", "sha256": ["64 uppercase hex"], "structural": true }
]
```

- Bootstrap 0.7.0 reads the v4 with an exact key set per entry (`class`,
  `sha256`), so the mark cannot go in the v4: the module would be refused on
  every installed bootstrap. Bootstrap 0.7.0 and core 0.7.8 never read the v5
  file, so a module with a v5 behaves on them exactly as without it.
- Core 0.7.9 reads the v5 only next to a valid v4. Both are verified with the
  release key; the v5 must name the same `moduleId` and `moduleJarSha256` and
  list exactly the same classes with the same digests as the v4, otherwise
  the module gets no alternative at all (`v5_v4_mismatch`,
  `v5_without_valid_v4`). Entry keys are exactly `class`, `sha256` and
  optional `structural` (a boolean).
- Mark a class structural only when the module's transform fails loudly when
  its point is missing or repeated, and the effect with the other mod's code is
  known.
- `Tools/New-SMBRuntimeModuleManifestV5.ps1 -ModuleRoot <dir> -StructuralClasses <class>...`
  (or `-AllClasses`) writes the v5 from the v4.
  `Sign-SMBRuntimeModulePackage.ps1` signs it in the same ceremony and refuses
  a v5 that does not match its v4; `Promote-SMBRuntimeModulePackage.ps1` and
  `New-SMBRuntimeEphemeralTestBundle.ps1` carry and sign it as a pair.

### Why a module stopped (core 0.7.9)

The status JSON read by Lua (`smbRuntimeGetStatus`) has `moduleIssues`:
entries `moduleId|modId|reason|target` joined by `;`, for every module that is
not running in this mode. `reason` is `foreign_piece` (another mod hands the
JVM a game class the module does not take, or bytes nobody foresaw),
`load_order` (another program loaded a class before the Runtime could prepare
it), `game_version`, `conflict` (two SMB modules on one class), `failed` or
`discovery_limit` (see below; `moduleId` and `target` are empty there).
With the Runtime healthy, the Runtime's Lua shows the main menu notice and the
in-world line (vanilla `ISModalRichText` and `player:Say`, the same path as
the health notice) for every such module whose mod is enabled, in the 19
locales (`UI_SMB_Runtime_Module_*`). A line said while the world was still
loading (the player is created before the screen shows the world) is said
again three seconds after the first player update, then at most every ten
minutes; this also applies to the health reminder. The line said in the world
is short (`UI_SMB_Runtime_Module_WorldOne` / `WorldMany`: the mod, how many
more, and that the main menu shows why), one or two lines in every locale;
the full reason and piece stay in the main menu notice.

### Module folders past the bootstrap's listing cut (core 0.7.9)

Every bootstrap up to 0.7.0 reads at most 1024 folders of each module search
root, in the file system's order, and only then sorts them. On a Steam
Workshop folder with more items, the SMB items (high IDs, last on NTFS) are
never seen and their modules stay out without a word: the Runtime is
`ready` with `modules` empty. The bootstrap does not change; the core
(`SMBRuntimeModuleDiscovery`) closes the gap in the same session:

- Before the modules are prepared, the core lists every root of the
  installed `bootstrap-config.json` and takes the folders past the 1024th
  directory, counted as the bootstrap counts them (a directory that is not a
  symbolic link, in listing order). A root with 1024 folders or fewer costs
  one listing and nothing else.
- In those folders it enters only `42/media/java/smb-runtime-module` (the
  folder as a mod), `mods/*` and `Contents/mods/*` that hold it. Every step
  stays inside the root; symbolic links and junctions are never entered.
- Each module folder found goes through the bootstrap's own verification,
  called on the installed bootstrap class: core manifest signature, game
  profile, module manifests and signatures, jar hash, jar boundary and, once
  the jar is attached with `Instrumentation.appendToSystemClassLoaderSearch`,
  the entrypoint source. A module ID the bootstrap already delivered keeps
  the bootstrap's choice; a module that shares a class entry with a
  delivered one is skipped, as the bootstrap isolates such pairs.
- Nothing is written: `bootstrap-config.json` and the installer's files stay
  as they are.
- The status JSON has `moduleDiscovery`
  (`limit=1024;roots;beyond;found;recovered;skipped;left;scanMs;verifyMs`),
  printed with the status in `console.txt` by the Lua companion. A module
  folder that could not go through that verification (installed bootstrap
  without the expected members) is reported in `moduleIssues` as
  `|<modId>|discovery_limit|`, and the notice tells the player to unsubscribe
  from unused items. A folder the verification refuses (bad signature, other
  game version) is only listed in `skipped`, as the bootstrap stays silent
  for the folders it sees and refuses.

Measured on NTFS (`Tools/Test-SMBRuntimeModuleDiscovery.ps1`): 900 folders,
7 ms; 1100 folders, 23 ms; 5000 folders, 488 ms with four threads. The
verification of the folders found costs what the bootstrap would have spent
on them (about one second for the six SMB modules).

## Core manifest and game profiles

Bootstrap 0.6.0 prefers `core-manifest-v2.json` with
`core-manifest-v2.sig`. Without either file it reads the v1 pair, which keeps
rollback to a previously published core possible. A half-present v2 pair
fails with `core_manifest_v2_incomplete` and never falls back to v1.

A release ships both pairs for the same core JAR, with the same
`releaseSequence` and `coreJarSha256`, signed in one ceremony:

- `core-manifest.json` (schema v1) pins one certified build and a bootstrap
  range ending below 0.6.0, so bootstraps 0.5.x keep loading the new core on
  that build;
- `core-manifest-v2.json` lists every certified profile and the policy for
  any other game JAR.

The v2 key set is closed: `schema`, `productId`, `keyId`, `releaseSequence`,
`coreVersion`, `runtimeProtocol`, `bootstrapMin`, `bootstrapMax`,
`coreJarSha256`, `capabilities`, `gameProfiles` and `uncertifiedGamePolicy`.

The bootstrap hashes the running game JAR and selects a profile:

- a hash listed in `gameProfiles` is `certified`, with that build;
- any other hash is `structural`, with build `uncertified`, only when
  `uncertifiedGamePolicy` is `structural`;
- with policy `reject` any other hash fails with `game_jar_hash_mismatch`.

The bootstrap hands the selection to the core through
`SMBRuntimeAgent.configureGameProfile(status, build, hash)` before modules are
configured. On the application class-loader route it then calls
`SMBRuntimeAgent.admitGameProfile(gameJar)`. A core without these methods is
older than 0.6.0 and may run only on a certified profile.

The core admits a profile independently:

- without a handoff it accepts only a JAR in its compiled certified list;
- a certified handoff must also be in that list, with the same build;
- a structural handoff is accepted as the signed manifest allowed it;
- every game symbol the core links against, recorded at build time in
  `META-INF/smb-runtime/game-symbols.txt`, must resolve in the running JAR,
  otherwise `game_symbol_missing`;
- the host target `LuaManager$Exposer` is transformed with its audited bytes
  on a certified profile and after full structural verification on a
  structural one.

Module selection follows the profile. A `transform` module rewrites exact game
bytes, so it activates only on a certified profile listed by the module;
otherwise it is skipped with `module_transform_requires_certified_game`,
`module_game_build_incompatible` or `module_game_hash_incompatible`. A
`runtime-abi` module activates on certified and structural profiles and still
owns its own compatibility checks.

The certified list lives in `Development/game-profiles.json`, registered from
real installations by `Tools/Register-SMBRuntimeGameProfile.ps1`. The build
refuses a core whose compiled list differs from that file and proves every
profile against its real JAR; the signing ceremony refuses a candidate whose
build evidence does not.

## Java API protocol 2

The entrypoint implements
`com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule`. The descriptor and
implementation must agree on module ID and exact target ownership. Runtime
rejects two legacy owners of the same target before any module is prepared.

### Per-target chains (`modules.chain.v1`)

A core whose signed manifest lists the capability `modules.chain.v1` lets
several leaves transform the same class. A leaf joins a chain by listing
`modules.chain.v1` both in `requiredCapabilities` (so an older core skips it
at bootstrap) and in `capabilities` (so the generic host sees it in the closed
descriptor). Its implementation overrides `acceptsTransformedInput()` to
return `true` and `chainOrder()` to place itself; a descriptor that advertises
the capability without that implementation is rejected as
`rejected_chain_contract`. The descriptor keeps its ten fields.

A leaf without the capability is a legacy owner. It always receives the
original game bytes, runs before every chain member, and still conflicts with
any other legacy owner of the same target (`rejected_target_conflict` before
load). Leaves already signed under the earlier contract therefore keep their
exact behavior and need no rebuild or new signature.

Preflight proves every leaf alone against the original bytes first; a leaf
failing there is `rejected_preflight` as before. Each target is then composed
in order (legacy owner, then `chainOrder()`, then module ID). When a chain
member fails its own anchor or verification on the output of an earlier
member, only that member is rejected (`rejected_target_conflict`, diagnostic
`chain_anchor_conflict`) and the composition is recomputed without it. Two
members changing the same method is not a conflict: the host records a
`chain_method_overlap` warning naming the target, method and members.

A member's transform reaches the JVM only after its own activation succeeded.
Each time a member activates, every target of that member is published again
with exactly the members active at that moment, in chain order (the prefix
outputs come from preflight; a member that fell in between makes the host
recompose on the activation thread). A class defined while later members are
still activating therefore carries the transform of every active owner. Any
owner whose transform is missing from the bytes the JVM defined never ends
active: one still waiting is refused before or right after its `activate()` as
`rejected_target_loaded_during_activation`, with the event
`target_defined_without_module` (target and the modules present in the bytes).
A failed activation leaves the published bytes without that member, and a
member that no longer composes is disabled as `rejected_chain_member_failed`. If the
JVM offers bytes that differ from the proven original, every owner of that
target is disabled (`rejected_runtime_input_mismatch`). A chain they shared
keeps working when a single member survives, by publishing that member's
proven standalone output; when two or more would survive, the host does not
recompose on the class-loading thread and disables them too
(`rejected_chain_member_failed`). A target already loaded before activation
rejects all of its owners and the remaining chains are recomposed. The host
target limit counts unique targets.

The host supplies a `SMBRuntimeModuleContext` containing the pinned game JAR,
selected `CLIENT` or `SERVER` mode, selected `INSTRUMENTATION` or `OFFLINE`
route and module-scoped generic services. The module, its context and the
host services do not expose `Instrumentation`, game types, another module or
Runtime implementation classes. The only path to instrumentation is the
optional consumer contract described in "Optional instrumentation".

Lifecycle:

1. instantiate without side effects;
2. compare `moduleId()` and `targetClasses()` with the signed descriptor;
3. call `prepare(context)`;
4. preflight every declared output before committing any output of the leaf;
5. publish one host-owned dispatcher;
6. call `activate(context)` only for an approved leaf;
7. call `exposeLua(exposer)` once per module and Exposer after activation.

Failure of one leaf preserves Vanilla bytes for that leaf and must not disable
the Runtime or another valid leaf.

No leaf may own `zombie/core/Core`. The offline route defines a transformed
target without a protection domain, and that class must keep the code source
of the game JAR. The core rejects such a descriptor with `protected_target`.

## Client route and the instrumentation bridge (0.7.0)

Project Zomboid 42.22.2 signs `projectzomboid.jar`. The JVM refuses a class
defined without the signers of its package, so the client route no longer
transforms in the system class loader. Since bootstrap 0.7.0 the official
loader only hosts the core and the verified leaves; it never defines a game
class itself. The core is admitted when the first application class loads
(`classloader_waiting_instrumentation`) and starts only when the bridge hands
it the JVM instrumentation: the host transformer and the protocol 2
transformer are then registered without retransformation, already loaded
targets are refused for their owners, the leaves are activated, and the
instrumentation is offered to the leaves signed for it. Every game class is
transformed inside its original definition and keeps the code source and
signers of its JAR. The game JAR on disk is never written; the game's
integrity report shows the bridge as one agent.

Another startup agent may run before the bridge and load a game class in its
premain (ZombieBuddy loads `zombie.Lua.LuaManager$Exposer` and patches
`exposeAll`). For the host target, the core then checks the original class
bytes in the admitted game JAR against the certified hash and adds its hook by
retransformation (`host_target_retransformed`). The buffer may carry the other
agent's patch, so on that path the hook is checked by structure (one
`exposeAll`, one return, no earlier hook), and the transformer stays
registered so a later retransformation by the other agent keeps the hook. A
leaf target already loaded at start still refuses only its owner
(`target_already_loaded`). On the instrumentation route only a declared target
loaded during a leaf's activation counts against that leaf; any other class may
load there.

Without the bridge line, bootstrap 0.7.0 starts nothing and changes no class.
Behind a bootstrap older than 0.7.0, which defines its targets itself, the
core refuses a signed game JAR (`signed_game_requires_reinstall`) and the game
starts without Runtime; on an unsigned game the old route keeps working.
The dedicated server route was already a `-javaagent` and is unchanged.

The official client launcher (`ProjectZomboid64.exe`) creates the JVM without
`jli.dll`, so `-javaagent` cannot start there. The installer therefore puts
the bridge in the stable bootstrap directory of every Windows client:

- `SMB_Runtime-instrument.dll`, loaded with `-agentpath`, loads the JVM's own
  `instrument.dll` with that JVM's `bin` directory as dependency root and
  forwards the bridge JAR next to it. It imports only `KERNEL32`, has no
  network or file writes, and starts nothing when a piece is missing.
- `SMB_Runtime-instrument.jar`, whose premain only calls
  `SMBRuntimeAgent.acceptInstrumentation(Instrumentation)`.

The core accepts that call once, only from the bridge class loaded from a JAR
whose SHA-256 the core pins, only when retransformation is supported, and
only after the leaves are active. It then calls
`com.simbaproduz.smbruntime.api.v2.SMBRuntimeInstrumentationConsumer.acceptInstrumentation`
on every active leaf that implements that interface and whose signed manifest
lists `jvm.instrumentation` in `capabilities`. The leaf must also list it in
`requiredCapabilities`, so a core older than 0.6.3, whose manifest lacks the
capability, refuses the leaf at bootstrap. A leaf that implements the
interface without the signed capability receives nothing
(`module_instrumentation_withheld`). Without the bridge no leaf receives
anything and the game starts normally.

Report events: `instrument_bridge_native` (what the DLL did),
`instrument_bridge_accepted` with the granted module ids, and
`instrument_bridge_rejected` with the reason.

## Java API protocol 1 (historical)

Previously published cores may continue to load leaves that implement
`com.simbaproduz.smbruntime.api.SMBRuntimeModule`. The generic candidate does
not package that API and does not activate protocol 1 descriptors. Protocol 1
remains relevant only to rollback evidence and is not valid for a migrated
leaf, a new leaf, VATHOS or a dedicated server module.

## Compatibility policy

- Leaf-only update: validate the leaf and the Runtime ABI contract. Do not
  require human regression of unrelated products.
- Runtime implementation update with unchanged protocol: run the automated
  host suite and targeted tests for touched generic capabilities.
- Runtime protocol change: migrate and revalidate only modules whose declared
  protocol range no longer accepts the host.
- A manifest schema change alone does not imply a dispatcher ABI change.
  Protocol 2 exists because the descriptor, lifecycle, process modes and
  public module API changed together.
- A missing or rejected optional module must never prevent Project Zomboid,
  the Runtime core or another valid module from starting.

The core Runtime runs on the certified game profiles its signed manifest
lists and, when that manifest allows it, on a structural profile verified by
symbol resolution and host-target structure (see "Core manifest and game
profiles"). A game update that keeps that surface intact no longer requires a
new Runtime release. `runtime-abi` removes only the module-level game-hash
declaration from bootstrap selection; it does not bypass the core's
fail-closed profile verification.
