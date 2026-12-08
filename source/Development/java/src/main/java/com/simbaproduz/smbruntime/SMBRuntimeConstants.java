package com.simbaproduz.smbruntime;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class SMBRuntimeConstants {
    static final String VERSION = "0.7.9";
    /**
     * Optional instrumentation bridge. Its premain hands the JVM
     * instrumentation to {@code SMBRuntimeAgent.acceptInstrumentation}; the
     * core accepts it only from this class loaded from a JAR whose SHA-256 is
     * listed here. The build refuses a bridge JAR that is not listed.
     */
    static final String INSTRUMENT_BRIDGE_CLASS =
            "com.simbaproduz.smbruntime.instrument.SMBRuntimeInstrumentBridge";
    static final Set<String> INSTRUMENT_BRIDGE_JAR_SHA256 = Set.of(
            "5750F47927868A1F6ED9BEF2161BC7DA799EEB13756DD651374BBBA265377E5D");
    /** Environment variable the native bridge sets with its own outcome. */
    static final String INSTRUMENT_BRIDGE_NATIVE_STATUS =
            "SMB_RUNTIME_INSTRUMENT_BRIDGE";
    /**
     * Game classes no leaf may own. The offline route defines a transformed
     * target without a protection domain, and {@code zombie.core.Core} must
     * keep the code source of the game JAR.
     */
    static final Set<String> PROTECTED_TARGETS = Set.of("zombie/core/Core");
    /**
     * Audited game profiles. Must equal Development/game-profiles.json; the
     * build refuses a mismatch. A certified profile pins the whole game JAR
     * and the exact host target bytes. One build may have more than one JAR
     * (42.23.0 RC1 and RC2): the JAR hash selects the profile, the build only
     * names it.
     */
    static final List<CertifiedProfile> CERTIFIED_PROFILES = List.of(
            new CertifiedProfile("42.20.4",
                    "80E405A4BFC42F6072E75B3735F458A6514143DA011D3226007DED305A442F44",
                    "BFCDCE638929E58FEDC8AC1D530CC95062FB7DF272CF1D86CB5AC087878DD462"),
            new CertifiedProfile("42.21",
                    "E1A69EB743EDE60B213A0FE7F8B83D4FCAB773036D256CC4543A336F3B058A33",
                    "9727656EFBC06D7772661775F7A6885C7976B9E09472D7B128A3D5638EA68EFA"),
            new CertifiedProfile("42.22.2",
                    "3C4A7C5F149D784758C6FB5F8FA85F3A21D572E38BC081400E89035F8120D287",
                    "1A043D546B691E8FD2B8974A554F2F4E01B2C528C6589B24DF563F352B757C1D"),
            new CertifiedProfile("42.23.0",
                    "08BCBEFE2C0E1B6EF7993571593D8A8C389A0F9DB0765F9D1E3A61DF9BF49EE9",
                    "3BCE919535167122D5F9012390DADD5C65FD1121FFCA0F9C870553B524B0452E"),
            new CertifiedProfile("42.23.0",
                    "99E9D7C5F055CA66DE6BDF8D415734B2DFA9B436FD17762DFD02763F3B5B98FC",
                    "3BCE919535167122D5F9012390DADD5C65FD1121FFCA0F9C870553B524B0452E"));
    static final int EXPECTED_CLASS_MAJOR = 69;
    static final String EXPOSER_CLASS = "zombie/Lua/LuaManager$Exposer";
    static final String LUA_BRIDGE_CLASS =
            "com/simbaproduz/smbruntime/SMBRuntimeLuaBridge";
    /**
     * Server the game starts for its own Host button. The client core adds the
     * dedicated Runtime arguments right before {@code new ProcessBuilder}, only
     * on a certified build whose class bytes are pinned here. The build proves
     * each pin against the CoopMaster of every profile JAR with that build, so
     * a build with two JARs keeps one pin only while both carry the same bytes.
     */
    static final String COOP_MASTER_CLASS = "zombie/network/CoopMaster";
    static final String COOP_LAUNCH_METHOD = "launchServer";
    static final String COOP_LAUNCH_DESCRIPTOR =
            "(Ljava/lang/String;Ljava/lang/String;IZ)V";
    static final String COOP_HOOK_CLASS =
            "com/simbaproduz/smbruntime/SMBRuntimeCoop";
    static final String COOP_HOOK_METHOD = "propagate";
    static final String COOP_COMPANION_HOOK_METHOD = "propagateWithCompanion";
    static final String COOP_HOOK_DESCRIPTOR = "(Ljava/util/List;)V";
    static final Map<String, String> COOP_MASTER_CLASS_SHA256 = Map.of(
            "42.20.4",
            "DF01FF398204C601C29C80745B32A18E596BF991C63CA3D7C777539FE9EA90E2",
            "42.21",
            "02F6659B2E96C2E4309A9FA0752F6A91DA97898D85C4ED60F662E63055A4854D",
            "42.22.2",
            "02F6659B2E96C2E4309A9FA0752F6A91DA97898D85C4ED60F662E63055A4854D",
            "42.23.0",
            "58C8991C92D6E0D5629F4072155463E5B62256E929F9FDCF19A477DEAA720E49");
    static final String APPLICATION_CLASS_LOADER =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader";

    private SMBRuntimeConstants() {
    }

    record CertifiedProfile(String gameBuild, String gameJarSha256,
            String exposerClassSha256) {
    }
}
