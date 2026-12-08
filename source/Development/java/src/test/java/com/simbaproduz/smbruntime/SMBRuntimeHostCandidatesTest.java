package com.simbaproduz.smbruntime;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Host button launcher ({@code zombie.network.CoopMaster}) with a copy of it
 * handed over by a performance agent, without a pinned agent or class hash.
 * One process per PZ Optimization folder: {@code <game jar> <pzopt root>}
 * where {@code <pzopt root>/agent/*.jar} and {@code <pzopt root>/overrides}
 * follow the player install. The game JAR must be on the class path.
 */
public final class SMBRuntimeHostCandidatesTest {
    private static final String COOP = SMBRuntimeConstants.COOP_MASTER_CLASS;
    private static int checks;

    private SMBRuntimeHostCandidatesTest() {
    }

    public static void main(String[] args) throws Exception {
        Path gameJar = Path.of(args[0]).toAbsolutePath().normalize();
        Path pzopt = Path.of(args[1]).toAbsolutePath().normalize();
        Path agent;
        try (var stream = Files.list(pzopt.resolve("agent"))) {
            agent = stream.filter(path -> path.toString().endsWith(".jar"))
                    .findFirst().orElseThrow().toAbsolutePath().normalize();
        }
        require(SMBRuntimeTargetSources.arrangedOverrides(agent) != null,
                "the PZ Optimization folder is not in the agent arrangement");
        String gameHash = SMBRuntimeHash.sha256(gameJar);
        require(SMBRuntimeGameProfiles.admit(gameJar, gameHash) == null,
                "game JAR not admitted: " + SMBRuntimeGameProfiles.lastDetail());
        String agentHash = SMBRuntimeHash.sha256(agent);
        SMBRuntimeTargetSources.agentRootsForTest(List.of(
                new SMBRuntimeTargetSources.AgentRoot(agent, agentHash,
                        pzopt.resolve("overrides").toRealPath())));
        SMBRuntimeTargetSources.rememberCoopCandidates(gameJar);

        byte[] game = read(gameJar, COOP);
        Path overrideFile = pzopt.resolve("overrides").resolve(COOP + ".class");
        boolean replaced = Files.isRegularFile(overrideFile);
        ClassLoader system = ClassLoader.getSystemClassLoader();

        byte[] fromGame = new SMBRuntimeTransformer().transform(null, system,
                COOP, null, null, game);
        require(fromGame != null && hooks(fromGame).equals(
                        List.of(SMBRuntimeConstants.COOP_HOOK_METHOD)),
                "game CoopMaster did not get exactly the plain hook");
        if (replaced) {
            byte[] copy = Files.readAllBytes(overrideFile);
            require(SMBRuntimeTargetSources.isCoopCandidate(SMBRuntimeHash.sha256(copy)),
                    "the agent copy of CoopMaster was not read as a candidate");
            byte[] fromCopy = new SMBRuntimeTransformer().transform(null, system,
                    COOP, null, null, copy);
            require(fromCopy != null && hooks(fromCopy).equals(
                            List.of(SMBRuntimeConstants.COOP_COMPANION_HOOK_METHOD)),
                    "agent CoopMaster did not get exactly the companion hook");
            byte[] other = ClassFile.of().transformClass(ClassFile.of().parse(copy),
                    ClassTransform.endHandler(builder -> builder.withMethod(
                            "smbUnknownCopy", MethodTypeDesc.of(ConstantDescs.CD_void),
                            ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                            method -> method.withCode(CodeBuilder::return_))));
            require(new SMBRuntimeTransformer().transform(null, system, COOP,
                            null, null, other) == null,
                    "an unknown CoopMaster copy was transformed");
        }

        Path bootstrap = Files.createTempDirectory("smb-host-candidates")
                .resolve("SMB_Runtime-bootstrap.jar");
        Files.write(bootstrap, new byte[] {1, 2, 3});
        Files.writeString(bootstrap.resolveSibling("bootstrap-config.json"), "{}");
        SMBRuntimeCoop.planForTest(new SMBRuntimeCoop.Plan(bootstrap,
                SMBRuntimeHash.sha256(bootstrap), gameJar, null));

        List<String> companion = launch("-javaagent:" + agent);
        require(SMBRuntimeCoop.propagateInto(companion, true) == null,
                "the selected agent was not kept for the hosted server");
        require(companion.get(1).equals("-javaagent:" + agent)
                        && companion.get(2).equals("-javaagent:" + bootstrap)
                        && companion.get(3).equals(SMBRuntimeCoop.MODE_ARGUMENT),
                "hosted server arguments out of order: " + companion);

        Path stranger = bootstrap.resolveSibling("other-agent.jar");
        Files.copy(agent, stranger);
        require("child_already_has_agent_or_runtime".equals(
                        SMBRuntimeCoop.propagateInto(launch("-javaagent:" + stranger), true)),
                "an agent the Runtime did not select was kept");
        require("child_already_has_agent_or_runtime".equals(
                        SMBRuntimeCoop.propagateInto(launch("-javaagent:" + agent), false)),
                "the plain hook kept an inherited agent");

        SMBRuntimeTargetSources.agentRootsForTest(List.of(
                new SMBRuntimeTargetSources.AgentRoot(agent,
                        "0".repeat(64), pzopt.resolve("overrides").toRealPath())));
        require("child_already_has_agent_or_runtime".equals(
                        SMBRuntimeCoop.propagateInto(launch("-javaagent:" + agent), true)),
                "an agent changed since startup was kept");

        List<String> plain = launch(null);
        require(SMBRuntimeCoop.propagateInto(plain, false) == null
                        && plain.get(1).equals("-javaagent:" + bootstrap),
                "plain hosted server lost the Runtime");
        if (args.length > 2) {
            Path bridge = Path.of(args[2]).toAbsolutePath().normalize();
            SMBRuntimeCoop.rememberBridge(stranger);
            List<String> unpinned = launch(null);
            require(SMBRuntimeCoop.propagateInto(unpinned, false) == null
                            && !unpinned.contains("-javaagent:" + stranger)
                            && !unpinned.contains(SMBRuntimeCoop.LATE_ARGUMENT),
                    "a bridge whose digest the core does not pin went to the hosted server");
            SMBRuntimeCoop.rememberBridge(bridge);
            List<String> bridged = launch(null);
            require(SMBRuntimeCoop.propagateInto(bridged, false) == null
                            && bridged.get(1).equals("-javaagent:" + bootstrap)
                            && bridged.get(2).equals("-javaagent:" + bridge)
                            && bridged.get(3).equals(SMBRuntimeCoop.MODE_ARGUMENT)
                            && bridged.contains(SMBRuntimeCoop.LATE_ARGUMENT)
                            && bridged.indexOf(SMBRuntimeCoop.LATE_ARGUMENT)
                                    < bridged.indexOf(SMBRuntimeCoop.SERVER_MAIN),
                    "the hosted server did not get the bridge right after the bootstrap: "
                            + bridged);
            List<String> bridgedCompanion = launch("-javaagent:" + agent);
            SMBRuntimeTargetSources.agentRootsForTest(List.of(
                    new SMBRuntimeTargetSources.AgentRoot(agent, agentHash,
                            pzopt.resolve("overrides").toRealPath())));
            require(SMBRuntimeCoop.propagateInto(bridgedCompanion, true) == null
                            && bridgedCompanion.get(1).equals("-javaagent:" + agent)
                            && bridgedCompanion.get(2).equals("-javaagent:" + bootstrap)
                            && bridgedCompanion.get(3).equals("-javaagent:" + bridge),
                    "PZ Optimization, bootstrap and bridge are out of order: "
                            + bridgedCompanion);
        }
        System.out.println("SMB_RUNTIME_HOST_CANDIDATES_PASS checks=" + checks
                + " agentCopy=" + replaced);
    }

    private static List<String> launch(String inherited) {
        List<String> arguments = new ArrayList<>(List.of(
                "C:\\game\\jre64\\bin\\java.exe", "-Xms64m", "-cp",
                "projectzomboid.jar", SMBRuntimeCoop.SERVER_MAIN, "-coop"));
        if (inherited != null) {
            arguments.add(1, inherited);
        }
        return arguments;
    }

    private static List<String> hooks(byte[] bytes) {
        List<String> result = new ArrayList<>();
        for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
            if (method.code().isEmpty()) {
                continue;
            }
            for (CodeElement element : method.code().get()) {
                if (element instanceof InvokeInstruction call
                        && SMBRuntimeConstants.COOP_HOOK_CLASS.equals(
                                call.owner().asInternalName())) {
                    result.add(call.name().stringValue());
                }
            }
        }
        return result;
    }

    private static byte[] read(Path jar, String internalName) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(internalName + ".class");
            try (InputStream input = zip.getInputStream(entry)) {
                return input.readAllBytes();
            }
        }
    }

    private static void require(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
