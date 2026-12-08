package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * G04 proof without the game: real leaf JARs (SMB Tattoo, SMB PED, SMB GORE,
 * SMB Manager, SMB ManagerServer, SMB SIDE B) composed by the protocol 2 host
 * against a certified game JAR. One scenario per process.
 *
 * <p>Leaves are wrapped so that {@code activate} records the call instead of
 * installing game-side surfaces; byte composition, ordering, conflicts and
 * lifecycle arbitration are what this harness proves. The {@code t-}
 * scenarios put the published SMB Tattoo next to a neutral chain member on
 * the four classes the SMB GORE shares with it, for builds where the GORE
 * itself does not exist yet. The system property {@code g04.route} selects
 * the route handed to the leaves ({@code offline} by default, or
 * {@code instrumentation}); composition happens in preflight either way.</p>
 */
public final class SMBRuntimeChainG04Harness {
    private static final String TATTOO =
            "com.simbaproduz.tattoo.runtime.TattooRuntimeModule";
    private static final String PED =
            "com.simbaproduz.ped.runtime.PedRuntimeModule";
    private static final String GORE =
            "com.simbaproduz.gore.runtime.GoreRuntimeModule";
    private static final String MANAGER =
            "com.simbaproduz.manager.runtime.ManagerRuntimeModule";
    private static final String MANAGER_SERVER =
            "com.simbaproduz.managerserver.runtime.ManagerServerRuntimeModule";
    private static final String SIDEB =
            "com.simbaproduz.sideb.runtime.SideBRuntimeModule";
    private static final String ANIMATION_PLAYER =
            "zombie/core/skinnedmodel/animation/AnimationPlayer";
    private static final String CHAIN =
            SMBRuntimeModuleDescriptorV2.CHAIN_CAPABILITY;
    /** The classes SMB GORE shares with the published SMB Tattoo. */
    static final List<String> TATTOO_SHARED = List.of(
            "zombie/core/skinnedmodel/DeadBodyAtlas",
            "zombie/core/skinnedmodel/model/ModelInstanceTextureCreator",
            "zombie/iso/objects/IsoDeadBody",
            "zombie/popman/NetworkZombieSimulator");

    private static SMBRuntimeExecutionRoute route =
            SMBRuntimeExecutionRoute.OFFLINE;
    private static Path gameJar;
    private static Path descriptorRoot;
    private static Path outputRoot;
    private static int checks;
    private static final List<String> report = new ArrayList<>();

    private SMBRuntimeChainG04Harness() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            throw new IllegalArgumentException(
                    "scenario, game JAR, descriptor root and output root required");
        }
        String scenario = args[0];
        gameJar = Path.of(args[1]).toAbsolutePath().normalize();
        descriptorRoot = Path.of(args[2]).toAbsolutePath().normalize();
        outputRoot = Path.of(args[3]).toAbsolutePath().normalize();
        String label = args.length > 4 ? args[4] : "new";
        if ("instrumentation".equals(System.getProperty("g04.route"))) {
            route = SMBRuntimeExecutionRoute.INSTRUMENTATION;
        }
        Files.createDirectories(outputRoot);
        switch (scenario) {
            case "a-client" -> chain(SMBRuntimeMode.CLIENT, false);
            case "a-client-flipped" -> chain(SMBRuntimeMode.CLIENT, true);
            case "a-server" -> chain(SMBRuntimeMode.SERVER, false);
            case "c-tattoo-late" -> tattooAfterChain();
            case "d-middle-transform" -> middle(false);
            case "d-middle-activation" -> middle(true);
            case "e-mismatch" -> runtimeMismatch();
            case "e-loaded" -> alreadyLoaded();
            case "f-tattoo-client" -> alone("tattoo", TATTOO,
                    SMBRuntimeMode.CLIENT, label);
            case "f-tattoo-server" -> alone("tattoo", TATTOO,
                    SMBRuntimeMode.SERVER, label);
            case "f-manager-client" -> alone("manager", MANAGER,
                    SMBRuntimeMode.CLIENT, label);
            case "f-managerserver-server" -> alone("managerserver",
                    MANAGER_SERVER, SMBRuntimeMode.SERVER, label);
            case "f-sideb-client" -> alone("sideb", SIDEB,
                    SMBRuntimeMode.CLIENT, label);
            case "g-legacy-pair" -> legacyPair();
            case "h-old-in-new" -> oldLeavesInNewCore();
            case "h-new-in-old" -> newLeavesInOldCore();
            case "f-gore-client" -> alone("gore", GORE,
                    SMBRuntimeMode.CLIENT, label);
            case "k-gore-animation-client" -> goreAnimation(
                    SMBRuntimeMode.CLIENT);
            case "k-gore-animation-server" -> goreAnimation(
                    SMBRuntimeMode.SERVER);
            case "t-tattoo-synthetic-client" -> tattooWithSynthetic(
                    SMBRuntimeMode.CLIENT, null);
            case "t-tattoo-synthetic-server" -> tattooWithSynthetic(
                    SMBRuntimeMode.SERVER, null);
            case "t-tattoo-synthetic-anchor" -> tattooWithSynthetic(
                    SMBRuntimeMode.CLIENT, "zombie/iso/objects/IsoDeadBody");
            case "t-tattoo-synthetic-mismatch" -> tattooSyntheticMismatch();
            case "t-legacy-pair" -> tattooLegacyPair();
            default -> throw new IllegalArgumentException(
                    "unknown scenario: " + scenario);
        }
        Files.write(outputRoot.resolve(scenario
                        + (scenario.startsWith("f-") ? "-" + label : "")
                        + ".txt"), report, StandardCharsets.UTF_8);
        System.out.println("SMB_RUNTIME_G04_PASS " + scenario
                + " checks=" + checks);
    }

    /** (a) and (b): Tattoo first, then PED and GORE in either order. */
    private static void chain(SMBRuntimeMode mode, boolean flipped)
            throws Exception {
        Leaf tattoo = Leaf.legacy(newModule(TATTOO));
        SMBRuntimeModule pedModule = newModule(PED);
        Leaf ped = flipped ? Leaf.chain(pedModule, 200)
                : Leaf.declared(pedModule);
        SMBRuntimeModule goreModule = newModule(GORE);
        Leaf gore = flipped ? Leaf.chain(goreModule, 100)
                : Leaf.declared(goreModule);
        List<Leaf> leaves = List.of(tattoo, ped, gore);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(mode,
                registration("tattoo", tattoo, false),
                registration("ped", ped, true),
                registration("gore", gore, true));
        Map<String, byte[]> originals = originals(leaves);
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        require(result.activeModules().equals(Set.of(tattoo.moduleId(),
                        ped.moduleId(), gore.moduleId())),
                "not every leaf activated: " + result.states());
        Map<String, List<String>> chains = dispatcher.preparedChains();
        int shared = 0;
        int isolated = 0;
        for (Map.Entry<String, byte[]> entry : originals.entrySet()) {
            String target = entry.getKey();
            List<String> members = chains.get(target);
            require(members != null && !members.isEmpty(),
                    "target without chain: " + target);
            if (members.size() > 1) {
                shared++;
            }
            List<String> expectedOrder = new ArrayList<>();
            for (Leaf leaf : orderedFor(target, tattoo, flipped
                    ? List.of(gore, ped) : List.of(ped, gore))) {
                expectedOrder.add(leaf.moduleId());
            }
            require(members.equals(expectedOrder),
                    "chain order mismatch on " + target + ": " + members);
            byte[] output = dispatcher.transformClass(target,
                    entry.getValue());
            byte[] expected = entry.getValue();
            for (String member : members) {
                expected = leafById(leaves, member).transformDirect(target,
                        expected);
            }
            require(Arrays.equals(output, expected),
                    "host output differs from the laboratory chain: "
                            + target);
            String load = verifyLoad(target, output);
            require(!load.startsWith("verify_error"),
                    "isolated load rejected " + target + ": " + load);
            if ("verified".equals(load)) {
                isolated++;
            }
            record("target", target + " chain=" + String.join(">", members)
                    + " sha256=" + sha256(output) + " load=" + load);
        }
        record("shared_targets", Integer.toString(shared));
        record("isolated_verified", isolated + "/" + originals.size());
        record("overlaps", String.join(" ; ", dispatcher.chainOverlaps()));
        for (Leaf leaf : leaves) {
            record("errors " + leaf.moduleId(),
                    dispatcher.errors(leaf.moduleId()).toString());
        }
    }

    /** (c): Tattoo forced after PED and GORE is refused by its own hash pin. */
    private static void tattooAfterChain() throws Exception {
        Leaf tattoo = Leaf.chain(newModule(TATTOO), 300);
        Leaf ped = Leaf.declared(newModule(PED));
        Leaf gore = Leaf.chain(newModule(GORE), 200);
        List<Leaf> leaves = List.of(tattoo, ped, gore);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration("tattoo", tattoo, true),
                registration("ped", ped, true),
                registration("gore", gore, true));
        Map<String, byte[]> originals = originals(leaves);
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        require("rejected_target_conflict".equals(
                        result.states().get(tattoo.moduleId())),
                "late Tattoo was not refused as a conflict: "
                        + result.states());
        require(result.activeModules().equals(
                        Set.of(ped.moduleId(), gore.moduleId())),
                "late Tattoo refusal changed PED or GORE");
        List<String> errors = dispatcher.errors(tattoo.moduleId());
        require(errors.stream().anyMatch(
                        error -> error.contains("chain_anchor_conflict")),
                "late Tattoo has no anchor conflict diagnostic: " + errors);
        record("tattoo_errors", errors.toString());
        for (String target : tattoo.targetClasses()) {
            require(dispatcher.preparedChains().get(target) == null
                            || !dispatcher.preparedChains().get(target)
                                    .contains(tattoo.moduleId()),
                    "refused Tattoo still contributes to " + target);
        }
    }

    /** (d): a failing middle member is removed and the chain recomputed. */
    private static void middle(boolean failActivation) throws Exception {
        Leaf ped = Leaf.declared(newModule(PED));
        MarkerLeaf marker = new MarkerLeaf(ANIMATION_PLAYER, 150);
        if (failActivation) {
            marker.failActivate = true;
        } else {
            marker.refuseTransformedInput = true;
        }
        Leaf middle = Leaf.chain(marker, 150);
        Leaf gore = Leaf.chain(newModule(GORE), 200);
        List<Leaf> leaves = List.of(ped, middle, gore);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration("ped", ped, true),
                new SMBRuntimeV2Dispatcher.Registration(
                        markerDescriptor(marker), middle),
                registration("gore", gore, true));
        Map<String, byte[]> originals = originals(leaves);
        marker.original = originals.get(ANIMATION_PLAYER).clone();
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        String expectedState = failActivation
                ? "rejected_activation" : "rejected_target_conflict";
        require(expectedState.equals(result.states().get(marker.moduleId())),
                "middle member state mismatch: " + result.states());
        require(result.activeModules().equals(
                        Set.of(ped.moduleId(), gore.moduleId())),
                "middle failure changed the other members");
        byte[] original = originals.get(ANIMATION_PLAYER);
        byte[] expected = gore.transformDirect(ANIMATION_PLAYER,
                ped.transformDirect(ANIMATION_PLAYER, original));
        byte[] output = dispatcher.transformClass(ANIMATION_PLAYER, original);
        require(Arrays.equals(output, expected),
                "chain was not recomputed without the middle member");
        require(!methodNames(output).contains("smbG04Marker"),
                "middle member change survived");
        record("animation_player_sha256", sha256(output));
        record("middle_calls", marker.calls.toString());
    }

    /** (e): a different input disables every leaf sharing the chain. */
    private static void runtimeMismatch() throws Exception {
        Leaf tattoo = Leaf.legacy(newModule(TATTOO));
        Leaf ped = Leaf.declared(newModule(PED));
        Leaf gore = Leaf.chain(newModule(GORE), 200);
        List<Leaf> leaves = List.of(tattoo, ped, gore);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration("tattoo", tattoo, false),
                registration("ped", ped, true),
                registration("gore", gore, true));
        Map<String, byte[]> originals = originals(leaves);
        dispatcher.preflight(originals);
        dispatcher.activatePrepared();
        byte[] different = originals.get(ANIMATION_PLAYER).clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(ANIMATION_PLAYER, different) == null,
                "mismatched input received chain bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        record("states", new TreeMap<>(result.states()).toString());
        require("rejected_runtime_input_mismatch".equals(
                        result.states().get(ped.moduleId()))
                        && "rejected_runtime_input_mismatch".equals(
                        result.states().get(gore.moduleId())),
                "owners of the mismatched target stayed active");
        require(result.activeModules().equals(Set.of(tattoo.moduleId()))
                        && result.approvedTargets().equals(
                        tattoo.targetClasses()),
                "Tattoo, the single survivor of its shared chains, did not"
                        + " keep exactly its targets: " + result);
        for (String target : tattoo.targetClasses()) {
            require(Arrays.equals(dispatcher.transformClass(target,
                            originals.get(target)),
                            tattoo.transformDirect(target,
                                    originals.get(target))),
                    "Tattoo did not fall back to its standalone output: "
                            + target);
        }
        int whole = fallenWhole(dispatcher, originals, tattoo, ped, gore);
        record("fallen_targets_vanilla", Integer.toString(whole));
        require(!gore.disableReasons.isEmpty() && !ped.disableReasons.isEmpty(),
                "fallen modules were not disabled: ped=" + ped.disableReasons
                        + " gore=" + gore.disableReasons);
        record("disable_reasons", "ped=" + ped.disableReasons + " gore="
                + gore.disableReasons + " tattoo=" + tattoo.disableReasons);
    }

    /**
     * A fallen module falls whole: every target it owns and Tattoo does not
     * returns no bytes (the class stays vanilla), never part of the module.
     */
    private static int fallenWhole(SMBRuntimeV2Dispatcher dispatcher,
            Map<String, byte[]> originals, Leaf survivor, Leaf... fallen)
            throws Exception {
        int checked = 0;
        for (Leaf leaf : fallen) {
            for (String target : leaf.targetClasses()) {
                if (survivor.targetClasses().contains(target)) {
                    continue;
                }
                require(dispatcher.transformClass(target,
                                originals.get(target)) == null,
                        leaf.moduleId() + " stayed applied on " + target
                                + " after falling");
                checked++;
            }
        }
        require(checked > 0, "no fallen target was checked");
        return checked;
    }

    /** (e): an already loaded shared target rejects all of its owners. */
    private static void alreadyLoaded() throws Exception {
        Leaf tattoo = Leaf.legacy(newModule(TATTOO));
        Leaf ped = Leaf.declared(newModule(PED));
        Leaf gore = Leaf.chain(newModule(GORE), 200);
        List<Leaf> leaves = List.of(tattoo, ped, gore);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration("tattoo", tattoo, false),
                registration("ped", ped, true),
                registration("gore", gore, true));
        Map<String, byte[]> originals = originals(leaves);
        dispatcher.preflight(originals);
        dispatcher.rejectAlreadyLoadedTargets(Set.of(ANIMATION_PLAYER));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        require("rejected_target_already_loaded".equals(
                        result.states().get(ped.moduleId()))
                        && "rejected_target_already_loaded".equals(
                        result.states().get(gore.moduleId())),
                "owners of the loaded target were not all rejected");
        require(result.activeModules().equals(Set.of(tattoo.moduleId())),
                "Tattoo did not survive alone: " + result.states());
        for (String target : tattoo.targetClasses()) {
            byte[] output = dispatcher.transformClass(target,
                    originals.get(target));
            require(Arrays.equals(output, tattoo.transformDirect(target,
                            originals.get(target))),
                    "Tattoo output was not recomputed alone: " + target);
        }
        int whole = fallenWhole(dispatcher, originals, tattoo, ped, gore);
        record("fallen_targets_vanilla", Integer.toString(whole));
    }

    /** (f): one leaf alone; the staged bytes are compared across cores. */
    private static void alone(String key, String entrypoint,
            SMBRuntimeMode mode, String label) throws Exception {
        Leaf leaf = Leaf.legacy(newModule(entrypoint));
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(mode,
                registration(key, leaf, false));
        Map<String, byte[]> originals = originals(List.of(leaf));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.preflight(originals);
        String state = result.states().get(leaf.moduleId());
        require(state != null && state.startsWith("prepared_"),
                key + " did not prepare alone: " + result.states());
        @SuppressWarnings("unchecked")
        Map<String, byte[]> staged = (Map<String, byte[]>) field(
                dispatcher, "staged");
        require(staged.keySet().equals(originals.keySet()),
                key + " staged target set mismatch");
        for (Map.Entry<String, byte[]> entry
                : new TreeMap<>(staged).entrySet()) {
            byte[] direct = leaf.transformDirect(entry.getKey(),
                    originals.get(entry.getKey()));
            require(Arrays.equals(entry.getValue(), direct),
                    key + " staged output differs from the leaf alone: "
                            + entry.getKey());
            record("target", key + "|" + mode + "|" + entry.getKey()
                    + "|" + sha256(entry.getValue()));
        }
        record("state", key + "|" + mode + "|" + label + "|" + state
                + "|targets=" + staged.size());
    }

    /** (g): two legacy owners of one target still conflict. */
    private static void legacyPair() {
        String tattoo = descriptor("tattoo", false).encode();
        String gore = descriptor("gore", false).encode();
        SMBRuntimeAgent.configureModules(new String[] {tattoo, gore});
        SMBRuntimeModulesV2.targetsForMode(SMBRuntimeMode.CLIENT, Set.of());
        String status = SMBRuntimeModulesV2.statusSummary();
        record("status", status);
        require(status.contains("com.simbaproduz.tattoo=rejected_target_conflict")
                        && status.contains(
                        "com.simbaproduz.gore=rejected_target_conflict"),
                "two legacy owners were not both rejected: " + status);
        boolean thrown = false;
        try {
            dispatcher(SMBRuntimeMode.CLIENT,
                    registration("tattoo", Leaf.legacy(newModule(TATTOO)),
                            false),
                    registration("gore", Leaf.legacy(newModule(GORE)), false));
        } catch (IllegalStateException expected) {
            thrown = true;
            record("dispatcher", expected.getMessage());
        } catch (ReflectiveOperationException unexpected) {
            throw new AssertionError(unexpected);
        }
        require(thrown, "dispatcher accepted two legacy owners");
    }

    /** (h): leaves signed before the chain contract keep failing closed. */
    private static void oldLeavesInNewCore() {
        String ped = descriptor("ped", false).encode();
        String gore = descriptor("gore", false).encode();
        SMBRuntimeAgent.configureModules(new String[] {ped, gore});
        SMBRuntimeModulesV2.targetsForMode(SMBRuntimeMode.CLIENT, Set.of());
        String status = SMBRuntimeModulesV2.statusSummary();
        record("status", status);
        require(status.contains("com.simbaproduz.ped=rejected_target_conflict")
                        && status.contains(
                        "com.simbaproduz.gore=rejected_target_conflict"),
                "old PED and GORE manifests did not fail closed: " + status);
    }

    /** (h): chain leaves on the published core fail closed. */
    private static void newLeavesInOldCore() throws Exception {
        String ped = descriptor("ped", true).encode();
        String gore = descriptor("gore", true).encode();
        SMBRuntimeAgent.configureModules(new String[] {ped, gore});
        SMBRuntimeModulesV2.targetsForMode(SMBRuntimeMode.CLIENT, Set.of());
        String status = SMBRuntimeModulesV2.statusSummary();
        record("status", status);
        require(status.contains("com.simbaproduz.ped=rejected_target_conflict")
                        && status.contains(
                        "com.simbaproduz.gore=rejected_target_conflict"),
                "published core accepted chain leaves: " + status);
        boolean thrown = false;
        try {
            dispatcher(SMBRuntimeMode.CLIENT,
                    registration("ped", Leaf.declared(newModule(PED)), true),
                    registration("gore", Leaf.chain(newModule(GORE), 200),
                            true));
        } catch (IllegalStateException expected) {
            thrown = true;
            record("dispatcher", expected.getMessage());
        }
        require(thrown, "published core dispatcher accepted a shared target");
    }


    /** The animation classes the GORE added to its targets. */
    private static final List<String> GORE_ANIMATION = List.of(
            "zombie/core/skinnedmodel/animation/AnimationClip",
            "zombie/core/skinnedmodel/animation/AnimationTrack",
            "zombie/core/skinnedmodel/model/jassimp/ImportedSkeleton");

    /**
     * Every published leaf next to the GORE with its own chain contract, in
     * one dispatcher: the GORE activates (no rejected_chain_contract), no
     * other leaf declares AnimationClip or AnimationTrack, and the host
     * output of both classes is the GORE alone.
     */
    private static void goreAnimation(SMBRuntimeMode mode) throws Exception {
        Map<String, String> owners = new LinkedHashMap<>();
        owners.put("tattoo", TATTOO);
        owners.put("manager", MANAGER);
        owners.put("managerserver", MANAGER_SERVER);
        owners.put("sideb", SIDEB);
        owners.put("ped", PED);
        owners.put("gore", GORE);
        Set<String> goreTargets = descriptor("gore", true).targets();
        record("gore_targets", goreTargets.size() + "|"
                + goreTargets.containsAll(GORE_ANIMATION));
        require(goreTargets.containsAll(GORE_ANIMATION),
                "GORE does not declare every animation class: " + goreTargets);
        for (String key : owners.keySet()) {
            if (key.equals("gore")) {
                continue;
            }
            Set<String> declared = descriptor(key, false).targets();
            for (String target : GORE_ANIMATION) {
                require(!declared.contains(target),
                        key + " declares " + target);
            }
            record("declared", key + "|targets=" + declared.size()
                    + "|animation=none");
        }
        List<Leaf> leaves = new ArrayList<>();
        List<SMBRuntimeV2Dispatcher.Registration> registrations =
                new ArrayList<>();
        for (Map.Entry<String, String> owner : owners.entrySet()) {
            boolean chainMember = owner.getKey().equals("ped")
                    || owner.getKey().equals("gore");
            Leaf leaf = chainMember ? Leaf.declared(newModule(owner.getValue()))
                    : Leaf.legacy(newModule(owner.getValue()));
            leaves.add(leaf);
            registrations.add(new SMBRuntimeV2Dispatcher.Registration(
                    descriptor(owner.getKey(), chainMember), leaf));
        }
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(gameJar,
                mode, route, registrations);
        List<Leaf> selected = new ArrayList<>();
        for (Leaf leaf : leaves) {
            if (registrations.stream().anyMatch(registration ->
                    registration.descriptor().moduleId().equals(leaf.moduleId())
                            && registration.descriptor().supports(mode))) {
                selected.add(leaf);
            }
        }
        Map<String, byte[]> originals = originals(selected);
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        for (Map.Entry<String, String> state : result.states().entrySet()) {
            require(state.getValue().startsWith("active_")
                            || state.getValue().startsWith("not_selected_"),
                    "leaf not active: " + state);
        }
        Leaf gore = leafById(leaves, "com.simbaproduz.gore");
        require(result.activeModules().contains(gore.moduleId()),
                "GORE did not activate: " + result.states());
        Map<String, List<String>> chains = dispatcher.preparedChains();
        for (String target : GORE_ANIMATION) {
            List<String> members = chains.get(target);
            require(List.of(gore.moduleId()).equals(members),
                    "another leaf composes " + target + ": " + members);
            byte[] output = dispatcher.transformClass(target,
                    originals.get(target));
            byte[] alone = gore.transformDirect(target, originals.get(target));
            require(Arrays.equals(output, alone),
                    "host output differs from the GORE alone: " + target);
            String load = verifyLoad(target, output);
            require(!load.startsWith("verify_error"),
                    "isolated load rejected " + target + ": " + load);
            record("animation", mode + "|" + target + "|chain="
                    + String.join(">", members) + "|sha256=" + sha256(output)
                    + "|load=" + load);
        }
        record("errors", dispatcher.errors(gore.moduleId()).toString());
    }

    /**
     * (t): the published Tattoo, a legacy owner signed before chains, next to
     * a neutral chain member on the four classes the GORE shares with it. The
     * Tattoo must transform exactly as alone, first, on the original bytes,
     * and the member must receive the Tattoo output. With {@code refusing}
     * the member refuses transformed input on that class only: it is refused
     * as a target conflict and the Tattoo keeps its standalone bytes.
     */
    private static void tattooWithSynthetic(SMBRuntimeMode mode,
            String refusing) throws Exception {
        Leaf tattoo = Leaf.legacy(newModule(TATTOO));
        SyntheticLeaf syntheticModule = new SyntheticLeaf();
        Leaf synthetic = Leaf.chain(syntheticModule, 200);
        List<Leaf> leaves = List.of(tattoo, synthetic);
        Map<String, byte[]> originals = originals(leaves);
        if (refusing != null) {
            syntheticModule.refuseTransformed(refusing,
                    originals.get(refusing));
        }
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(mode,
                registration("tattoo", tattoo, false),
                new SMBRuntimeV2Dispatcher.Registration(
                        syntheticDescriptor(true), synthetic));
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        record("states", new TreeMap<>(result.states()).toString());
        record("route", route.name().toLowerCase(java.util.Locale.ROOT));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, byte[]>> standalone =
                (Map<String, Map<String, byte[]>>) field(dispatcher,
                        "standaloneOutputs");
        Map<String, List<String>> seen = new TreeMap<>();
        for (String target : TATTOO_SHARED) {
            seen.put(target, List.copyOf(syntheticModule.seen(target)));
        }
        if (refusing != null) {
            require("rejected_target_conflict".equals(
                            result.states().get(synthetic.moduleId())),
                    "refusing member was not a target conflict: "
                            + result.states());
            require(result.activeModules().equals(Set.of(tattoo.moduleId())),
                    "member refusal changed the Tattoo: " + result.states());
            require(dispatcher.errors(synthetic.moduleId()).stream().anyMatch(
                            error -> error.contains("chain_anchor_conflict")),
                    "refusal has no anchor conflict diagnostic");
            record("synthetic_errors",
                    dispatcher.errors(synthetic.moduleId()).toString());
        } else {
            require(result.activeModules().equals(Set.of(tattoo.moduleId(),
                            synthetic.moduleId())),
                    "Tattoo and member did not both activate: "
                            + result.states());
        }
        Map<String, List<String>> chains = dispatcher.preparedChains();
        int shared = 0;
        for (String target : new TreeMap<>(originals).keySet()) {
            byte[] original = originals.get(target);
            byte[] alone = tattoo.transformDirect(target, original);
            require(Arrays.equals(standalone.get(tattoo.moduleId())
                            .get(target), alone),
                    "Tattoo standalone proof differs from the Tattoo alone: "
                            + target);
            byte[] output = dispatcher.transformClass(target, original);
            List<String> members = chains.get(target);
            boolean composed = TATTOO_SHARED.contains(target)
                    && refusing == null;
            byte[] expected = composed
                    ? synthetic.transformDirect(target, alone) : alone;
            require(Arrays.equals(output, expected),
                    "host output differs from the expected chain: " + target);
            require(members != null && members.equals(composed
                            ? List.of(tattoo.moduleId(), synthetic.moduleId())
                            : List.of(tattoo.moduleId())),
                    "chain members mismatch on " + target + ": " + members);
            if (composed) {
                shared++;
                require(seen.get(target).equals(List.of(sha256(original),
                                sha256(alone))),
                        "member did not see the original alone and then the"
                                + " Tattoo output on " + target + ": "
                                + seen.get(target));
                require(methodNames(output).contains("smbG04Synthetic")
                                && !methodNames(alone).contains(
                                        "smbG04Synthetic"),
                        "member marker missing on " + target);
            }
            String load = verifyLoad(target, output);
            require(!load.startsWith("verify_error"),
                    "isolated load rejected " + target + ": " + load);
            record("target", target + " chain="
                    + (members == null ? "-" : String.join(">", members))
                    + " tattoo_alone=" + sha256(alone)
                    + " sha256=" + sha256(output) + " load=" + load);
        }
        require(refusing != null || shared == TATTOO_SHARED.size(),
                "not every shared class was composed: " + shared);
        record("shared_targets", Integer.toString(shared));
        record("member_inputs", seen.toString());
    }

    /**
     * (t): a different input on a class only the Tattoo owns disables the
     * Tattoo; the member, now alone on the shared classes, keeps its own
     * standalone output proven on the original bytes.
     */
    private static void tattooSyntheticMismatch() throws Exception {
        Leaf tattoo = Leaf.legacy(newModule(TATTOO));
        SyntheticLeaf syntheticModule = new SyntheticLeaf();
        Leaf synthetic = Leaf.chain(syntheticModule, 200);
        Map<String, byte[]> originals = originals(List.of(tattoo, synthetic));
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration("tattoo", tattoo, false),
                new SMBRuntimeV2Dispatcher.Registration(
                        syntheticDescriptor(true), synthetic));
        dispatcher.preflight(originals);
        dispatcher.activatePrepared();
        String only = "zombie/VirtualZombieManager";
        require(tattoo.targetClasses().contains(only)
                        && !TATTOO_SHARED.contains(only),
                "fixture class is not a Tattoo-only target: " + only);
        byte[] different = originals.get(only).clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(only, different) == null,
                "mismatched input received the Tattoo bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        record("states", new TreeMap<>(result.states()).toString());
        require("rejected_runtime_input_mismatch".equals(
                        result.states().get(tattoo.moduleId())),
                "Tattoo stayed active after the mismatch: " + result.states());
        require(result.activeModules().equals(Set.of(synthetic.moduleId())),
                "member did not survive alone: " + result.states());
        require(!tattoo.disableReasons.isEmpty(),
                "fallen Tattoo was not disabled");
        for (String target : TATTOO_SHARED) {
            byte[] output = dispatcher.transformClass(target,
                    originals.get(target));
            require(Arrays.equals(output, synthetic.transformDirect(target,
                            originals.get(target))),
                    "member did not fall back to its standalone output: "
                            + target);
            record("target", target + " survivor=" + synthetic.moduleId()
                    + " sha256=" + sha256(output));
        }
        for (String target : tattoo.targetClasses()) {
            if (!TATTOO_SHARED.contains(target)) {
                require(dispatcher.transformClass(target,
                                originals.get(target)) == null,
                        "fallen Tattoo stayed applied on " + target);
            }
        }
        record("disable_reasons", tattoo.disableReasons.toString());
    }

    /** (t): the Tattoo and a legacy leaf on the same classes still conflict. */
    private static void tattooLegacyPair() throws Exception {
        String tattoo = descriptor("tattoo", false).encode();
        String other = syntheticDescriptor(false).encode();
        SMBRuntimeAgent.configureModules(new String[] {tattoo, other});
        SMBRuntimeModulesV2.targetsForMode(SMBRuntimeMode.CLIENT, Set.of());
        String status = SMBRuntimeModulesV2.statusSummary();
        record("status", status);
        require(status.contains("com.simbaproduz.tattoo=rejected_target_conflict")
                        && status.contains(SyntheticLeaf.ID
                        + "=rejected_target_conflict"),
                "two legacy owners were not both rejected: " + status);
        boolean thrown = false;
        try {
            dispatcher(SMBRuntimeMode.CLIENT,
                    registration("tattoo", Leaf.legacy(newModule(TATTOO)),
                            false),
                    new SMBRuntimeV2Dispatcher.Registration(
                            syntheticDescriptor(false),
                            Leaf.legacy(new SyntheticLeaf())));
        } catch (IllegalStateException expected) {
            thrown = true;
            record("dispatcher", expected.getMessage());
        }
        require(thrown, "dispatcher accepted two legacy owners");
    }

    private static SMBRuntimeModuleDescriptorV2 syntheticDescriptor(
            boolean chainMember) {
        LinkedHashSet<String> capabilities = new LinkedHashSet<>();
        capabilities.add("g04.synthetic");
        if (chainMember) {
            capabilities.add(CHAIN);
        }
        return new SMBRuntimeModuleDescriptorV2(SyntheticLeaf.ID,
                "SMB_G04Synthetic", "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                SyntheticLeaf.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT, SMBRuntimeMode.SERVER),
                capabilities, new LinkedHashSet<>(TATTOO_SHARED));
    }

    private static List<Leaf> orderedFor(String target, Leaf legacy,
            List<Leaf> chain) {
        List<Leaf> result = new ArrayList<>();
        if (legacy.targetClasses().contains(target)) {
            result.add(legacy);
        }
        for (Leaf leaf : chain) {
            if (leaf.targetClasses().contains(target)) {
                result.add(leaf);
            }
        }
        return result;
    }

    private static Leaf leafById(List<Leaf> leaves, String moduleId) {
        for (Leaf leaf : leaves) {
            if (leaf.moduleId().equals(moduleId)) {
                return leaf;
            }
        }
        throw new AssertionError("unknown leaf " + moduleId);
    }

    private static SMBRuntimeV2Dispatcher dispatcher(SMBRuntimeMode mode,
            SMBRuntimeV2Dispatcher.Registration... registrations) {
        return new SMBRuntimeV2Dispatcher(gameJar, mode, route,
                List.of(registrations));
    }

    private static SMBRuntimeV2Dispatcher.Registration registration(
            String key, Leaf leaf, boolean chainMember) {
        return new SMBRuntimeV2Dispatcher.Registration(
                descriptor(key, chainMember), leaf);
    }

    private static SMBRuntimeModuleDescriptorV2 descriptor(String key,
            boolean chainMember) {
        SMBRuntimeModuleDescriptorV2 signed;
        try {
            signed = SMBRuntimeModuleDescriptorV2.decode(Files.readString(
                    descriptorRoot.resolve(key + ".descriptor"),
                    StandardCharsets.UTF_8).replace("\r", "")
                    .replace("\n", ""));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        LinkedHashSet<String> capabilities =
                new LinkedHashSet<>(signed.capabilities());
        if (chainMember) {
            capabilities.add(CHAIN);
        } else {
            capabilities.remove(CHAIN);
        }
        return new SMBRuntimeModuleDescriptorV2(signed.moduleId(),
                signed.modId(), signed.moduleVersion(),
                signed.moduleProtocol(), signed.entrypoint(),
                signed.compatibilityMode(), signed.modes(), capabilities,
                signed.targets());
    }

    private static SMBRuntimeModuleDescriptorV2 markerDescriptor(
            MarkerLeaf marker) {
        return new SMBRuntimeModuleDescriptorV2(marker.moduleId(),
                "SMB_G04Marker", "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                MarkerLeaf.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of("g04.marker", CHAIN),
                marker.targetClasses());
    }

    private static SMBRuntimeModule newModule(String className)
            throws ReflectiveOperationException {
        Object instance = Class.forName(className, true,
                SMBRuntimeChainG04Harness.class.getClassLoader())
                .getDeclaredConstructor().newInstance();
        return (SMBRuntimeModule) instance;
    }

    private static Map<String, byte[]> originals(List<Leaf> leaves)
            throws IOException {
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (Leaf leaf : leaves) {
            targets.addAll(leaf.targetClasses());
        }
        LinkedHashMap<String, byte[]> result = new LinkedHashMap<>();
        try (ZipFile jar = new ZipFile(gameJar.toFile())) {
            for (String target : targets) {
                ZipEntry entry = jar.getEntry(target + ".class");
                require(entry != null, "game class missing: " + target);
                try (InputStream input = jar.getInputStream(entry)) {
                    result.put(target, input.readAllBytes());
                }
            }
        }
        return result;
    }

    /**
     * Defines the transformed class and the game classes it needs in a
     * throwaway loader and links it without running static initializers.
     */
    private static String verifyLoad(String target, byte[] bytes)
            throws IOException {
        String name = target.replace('/', '.');
        try (ZipFile jar = new ZipFile(gameJar.toFile())) {
            Isolated loader = new Isolated(
                    SMBRuntimeChainG04Harness.class.getClassLoader(), jar,
                    name, bytes);
            Class<?> type = Class.forName(name, false, loader);
            type.getDeclaredMethods();
            return "verified";
        } catch (VerifyError error) {
            return "verify_error " + error.getMessage().lines().findFirst()
                    .orElse("");
        } catch (LinkageError | ClassNotFoundException error) {
            Throwable cause = error.getCause() == null ? error
                    : error.getCause();
            if (cause instanceof VerifyError verify) {
                return "verify_error " + verify.getMessage();
            }
            return "linked_with " + error.getClass().getSimpleName();
        }
    }

    private static final class Isolated extends ClassLoader {
        private final ZipFile jar;
        private final String name;
        private final byte[] bytes;

        Isolated(ClassLoader parent, ZipFile jar, String name, byte[] bytes) {
            super(parent);
            this.jar = jar;
            this.name = name;
            this.bytes = bytes;
        }

        @Override
        protected Class<?> loadClass(String requested, boolean resolve)
                throws ClassNotFoundException {
            synchronized (getClassLoadingLock(requested)) {
                Class<?> loaded = findLoadedClass(requested);
                if (loaded != null) {
                    return loaded;
                }
                byte[] body = requested.equals(name) ? bytes
                        : read(requested.replace('.', '/'));
                if (body == null) {
                    return super.loadClass(requested, resolve);
                }
                return defineClass(requested, body, 0, body.length);
            }
        }

        private byte[] read(String internalName) {
            ZipEntry entry = jar.getEntry(internalName + ".class");
            if (entry == null) {
                return null;
            }
            try (InputStream input = jar.getInputStream(entry)) {
                return input.readAllBytes();
            } catch (IOException exception) {
                return null;
            }
        }
    }

    private static Object field(Object owner, String name)
            throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static List<String> methodNames(byte[] bytes) {
        List<String> names = new ArrayList<>();
        ClassFile.of().parse(bytes).methods().forEach(
                method -> names.add(method.methodName().stringValue()));
        return names;
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte value : digest) {
                hex.append(String.format("%02X", value & 0xFF));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void record(String key, String value) {
        report.add(key + "=" + value);
    }

    private static void require(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    /**
     * Wraps a real leaf. {@code activate} is recorded but not forwarded,
     * because real activation installs game-side surfaces.
     */
    private static final class Leaf implements SMBRuntimeModule {
        private final SMBRuntimeModule inner;
        private final Integer order;
        private final boolean declared;
        private final List<String> disableReasons = new ArrayList<>();
        private boolean enabled;

        private Leaf(SMBRuntimeModule inner, Integer order, boolean declared) {
            this.inner = inner;
            this.order = order;
            this.declared = declared;
        }

        static Leaf legacy(SMBRuntimeModule inner) {
            return new Leaf(inner, null, false);
        }

        static Leaf chain(SMBRuntimeModule inner, int order) {
            return new Leaf(inner, order, false);
        }

        /** Uses the order the leaf declares in its own code. */
        static Leaf declared(SMBRuntimeModule inner) {
            return new Leaf(inner, null, true);
        }

        @Override
        public String moduleId() {
            return inner.moduleId();
        }

        @Override
        public Set<String> targetClasses() {
            return inner.targetClasses();
        }

        @Override
        public int chainOrder() {
            return declared ? inner.chainOrder()
                    : order == null ? 0 : order;
        }

        @Override
        public boolean acceptsTransformedInput() {
            return declared ? inner.acceptsTransformedInput() : order != null;
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) throws Exception {
            inner.prepare(context);
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original)
                throws Exception {
            return inner.transformClass(internalName, original);
        }

        byte[] transformDirect(String internalName, byte[] input)
                throws Exception {
            byte[] output = inner.transformClass(internalName, input.clone());
            return output == null ? input.clone() : output;
        }

        @Override
        public void activate(SMBRuntimeModuleContext context)
                throws Exception {
            if (inner instanceof MarkerLeaf marker) {
                marker.activate(context);
            }
        }

        @Override
        public boolean setEnabled(boolean requested, String source) {
            if (!requested) {
                disableReasons.add(source);
            }
            enabled = requested;
            return enabled;
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }
    }

    /**
     * Neutral chain member on the four classes the GORE shares with the
     * Tattoo. It adds one private method to each class and records the
     * SHA-256 of every input it receives.
     */
    public static final class SyntheticLeaf implements SMBRuntimeModule {
        static final String ID = "com.simbaproduz.g04.synthetic";
        private final Map<String, List<String>> seen = new LinkedHashMap<>();
        private String refusedTarget;
        private byte[] refusedOriginal;

        @Override
        public String moduleId() {
            return ID;
        }

        @Override
        public Set<String> targetClasses() {
            return new LinkedHashSet<>(TATTOO_SHARED);
        }

        @Override
        public int chainOrder() {
            return 200;
        }

        @Override
        public boolean acceptsTransformedInput() {
            return true;
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] input) {
            seen.computeIfAbsent(internalName, ignored -> new ArrayList<>())
                    .add(sha256(input));
            if (internalName.equals(refusedTarget)
                    && !Arrays.equals(input, refusedOriginal)) {
                throw new IllegalStateException("synthetic anchor not found");
            }
            return ClassFile.of().transformClass(ClassFile.of().parse(input),
                    ClassTransform.endHandler(builder -> builder.withMethod(
                            "smbG04Synthetic",
                            MethodTypeDesc.of(ConstantDescs.CD_void),
                            ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                            method -> method.withCode(CodeBuilder::return_))));
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }

        void refuseTransformed(String target, byte[] original) {
            refusedTarget = target;
            refusedOriginal = original.clone();
        }

        List<String> seen(String target) {
            return seen.getOrDefault(target, List.of());
        }
    }

    /** Neutral middle member that adds one private method to its target. */
    public static final class MarkerLeaf implements SMBRuntimeModule {
        private final String target;
        private final int order;
        private final List<String> calls = new ArrayList<>();
        private boolean failActivate;
        private boolean refuseTransformedInput;
        private byte[] original;

        public MarkerLeaf() {
            this(ANIMATION_PLAYER, 150);
        }

        MarkerLeaf(String target, int order) {
            this.target = target;
            this.order = order;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.g04.marker";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of(target);
        }

        @Override
        public int chainOrder() {
            return order;
        }

        @Override
        public boolean acceptsTransformedInput() {
            return true;
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            calls.add("prepare");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] input) {
            calls.add("transform");
            if (refuseTransformedInput && original != null
                    && !Arrays.equals(input, original)) {
                throw new IllegalStateException("marker anchor not found");
            }
            return ClassFile.of().transformClass(ClassFile.of().parse(input),
                    ClassTransform.endHandler(builder -> builder.withMethod(
                            "smbG04Marker",
                            MethodTypeDesc.of(ConstantDescs.CD_void),
                            ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                            method -> method.withCode(CodeBuilder::return_))));
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            calls.add("activate");
            if (failActivate) {
                throw new IllegalStateException("marker activation failure");
            }
        }
    }
}
