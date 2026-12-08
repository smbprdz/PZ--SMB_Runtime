package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeHostServices;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeInstrumentationConsumer;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.DiscontinuedInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Product-neutral protocol 2 lifecycle and atomic preflight engine.
 *
 * <p>This class does not register JVM transformers. It prepares a complete,
 * immutable transform map that a single host-owned dispatcher can publish
 * only after every target of a leaf has passed. One failing leaf is rejected
 * without activating it or affecting another leaf.</p>
 *
 * <p>Several leaves may transform the same class through a per-target chain.
 * A legacy leaf (one whose signed descriptor does not advertise
 * {@code modules.chain.v1}) always receives the original game bytes, runs
 * first and never shares a target with another legacy leaf. Chain members
 * follow in {@link SMBRuntimeModule#chainOrder()} order, each one receiving
 * the output of the previous step. Every leaf is first proven alone against
 * the original bytes; a chain member that then fails its own anchor or
 * verification on the output of an earlier member is rejected as a target
 * conflict, while the earlier members keep their place. Two members changing
 * the same method is only reported as an overlap warning.</p>
 *
 * <p>During activation a target is published again each time one of its
 * members becomes active, with exactly the members active at that moment, so
 * a class defined while later members are still activating carries the
 * transform of every active owner and none of an inactive one. An owner whose
 * transform is missing from the bytes the JVM defined never ends active: it is
 * refused as {@code rejected_target_loaded_during_activation}.</p>
 *
 * <p>Since core 0.7.9 a target may have several candidate inputs (the game
 * bytes and copies another mod hands the JVM). Each candidate is a variant
 * with its own chain of the owners admitted to it: an owner that signed the
 * bytes ({@link Admission#SIGNED}) must transform them, an owner that marked
 * the class structural ({@link Admission#STRUCTURAL}) joins only when its own
 * transform applies to them. When the class is defined, exact byte equality
 * picks the variant; an active owner not admitted to it is disabled as
 * {@code rejected_runtime_input_unaccepted}, and bytes that are no candidate
 * disable every active owner as before.</p>
 */
final class SMBRuntimeV2Dispatcher implements ClassFileTransformer {
    static final int CONTRACT_VERSION = 2;
    static final String CHAIN_CAPABILITY =
            SMBRuntimeModuleDescriptorV2.CHAIN_CAPABILITY;
    private static final int MAX_TARGETS = 512;
    private static final int MAX_CLASS_BYTES = 16 * 1024 * 1024;
    private static final long MAX_LEAF_BYTES = 64L * 1024L * 1024L;
    private static final long MAX_TOTAL_BYTES = 128L * 1024L * 1024L;
    private static final int MAX_DIAGNOSTICS = 256;
    private static final int MAX_EVENT_FIELD_PAIRS = 16;
    private static final int MAX_CHAIN_OVERLAPS = 256;
    private static final String CLASS_MEMBER = "<class>";
    private static final ClassFile CLASS_VERIFIER = ClassFile.of(
            ClassFile.ClassHierarchyResolverOption.of(
                    ClassHierarchyResolver.ofResourceParsing(
                            ClassLoader.getSystemClassLoader())));

    interface DiagnosticSink {
        void event(String moduleId, String event, Map<String, String> fields);

        void error(String moduleId, String code, String detail);
    }

    /** Set while {@link #transformClass} runs on the class-loading thread. */
    private static final ThreadLocal<Boolean> CLASS_LOAD = new ThreadLocal<>();

    /** Whether the current thread is inside {@link #transformClass}. */
    static boolean onClassLoadThread() {
        return Boolean.TRUE.equals(CLASS_LOAD.get());
    }

    private static final DiagnosticSink NO_DIAGNOSTICS =
            new DiagnosticSink() {
                @Override
                public void event(String moduleId, String event,
                        Map<String, String> fields) {
                }

                @Override
                public void error(String moduleId, String code,
                        String detail) {
                }
            };

    record Registration(SMBRuntimeModuleDescriptorV2 descriptor,
                        SMBRuntimeModule module,
                        String implementationId,
                        Set<String> implementationTargets) {
        Registration {
            if (descriptor == null || module == null
                    || implementationId == null
                    || implementationTargets == null) {
                throw new IllegalArgumentException("null registration");
            }
            implementationTargets = Collections.unmodifiableSet(
                    new LinkedHashSet<>(implementationTargets));
        }

        Registration(SMBRuntimeModuleDescriptorV2 descriptor,
                SMBRuntimeModule module) {
            this(descriptor, module, module.moduleId(),
                    module.targetClasses());
        }
    }

    record InstallResult(Map<String, String> states,
                         Set<String> activeModules,
                         Set<String> approvedTargets) {
        InstallResult {
            states = Map.copyOf(states);
            activeModules = Set.copyOf(activeModules);
            approvedTargets = Set.copyOf(approvedTargets);
        }
    }

    private record StepFailure(String moduleId, String state, String code,
                               String detail, String target) {
    }

    /** How one leaf may receive one candidate input of one target. */
    enum Admission {
        /** The leaf does not take these bytes. */
        NONE,
        /** The bytes are the game's or listed by the leaf: it must transform them. */
        SIGNED,
        /** The leaf takes them only when its own transform applies to them. */
        STRUCTURAL
    }

    /** A leaf refused for one target before any composition. */
    private static final class TargetRefusal extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String target;
        private final String state;
        private final String code;
        private final String detail;

        private TargetRefusal(String target, String state, String code,
                String detail) {
            super(detail, null, false, false);
            this.target = target;
            this.state = state;
            this.code = code;
            this.detail = detail;
        }
    }

    private static final char VARIANT_SEPARATOR = '\t';

    /**
     * One composed target. {@code prefixes} holds the output after each
     * applied member, in chain order; the last one is {@code output}.
     */
    private record TargetChain(byte[] output, List<String> applied,
                               StepFailure failure, List<String> overlaps,
                               List<byte[]> prefixes) {
    }

    private record ChainRun(List<String> members,
                            Map<String, byte[]> outputs,
                            Map<String, List<String>> chains,
                            List<String> overlaps,
                            Map<String, List<byte[]>> prefixes) {
    }

    private record Disable(String moduleId, SMBRuntimeModule module,
                           String reason) {
    }

    private final Path gameJar;
    private final SMBRuntimeMode mode;
    private final SMBRuntimeExecutionRoute route;
    private final List<Registration> selected;
    private final Map<String, Registration> registrationsById;
    private final Map<String, List<String>> targetChains;
    private final LinkedHashMap<String, String> states = new LinkedHashMap<>();
    private final LinkedHashMap<String, ScopedServices> services =
            new LinkedHashMap<>();
    private final LinkedHashMap<String, SMBRuntimeModule> active =
            new LinkedHashMap<>();
    private final LinkedHashMap<String, SMBRuntimeModule> prepared =
            new LinkedHashMap<>();
    private final LinkedHashMap<String, SMBRuntimeModuleContext> contexts =
            new LinkedHashMap<>();
    private final IdentityHashMap<Object, Set<String>> luaExposed =
            new IdentityHashMap<>();
    private final LinkedHashSet<String> prematureTargetLoads =
            new LinkedHashSet<>();
    private final LinkedHashMap<String, String[]> prematureDefinitions =
            new LinkedHashMap<>();
    /** Leaf id to the output it proved alone, per variant key. */
    private final HashMap<String, Map<String, byte[]>> standaloneOutputs =
            new HashMap<>();
    /** {@code moduleId + TAB + variantKey} of every structural admission. */
    private final HashSet<String> structuralAdmissions = new HashSet<>();
    /** Leaf id to the target its last refusal or disable was about. */
    private final LinkedHashMap<String, String> issueTargets =
            new LinkedHashMap<>();
    /** Targets already defined when the Runtime started, awaiting retransformation. */
    private final LinkedHashSet<String> lateTargets = new LinkedHashSet<>();
    /** Every candidate input, by variant key. */
    private Map<String, byte[]> variantInputs = Map.of();
    /** Variant keys of each target, base candidate first. */
    private Map<String, List<String>> variantsByTarget = Map.of();
    private final AtomicBoolean preflightAttempted = new AtomicBoolean();
    private final AtomicBoolean activationAttempted = new AtomicBoolean();
    private Map<String, byte[]> staged = Map.of();
    private Map<String, byte[]> stagedOriginals = Map.of();
    private Map<String, List<String>> stagedChains = Map.of();
    private Map<String, List<byte[]>> stagedPrefixes = Map.of();
    /** Targets the JVM has defined (or retransformed) since activation. */
    private final HashSet<String> definedTargets = new HashSet<>();
    private List<String> chainOverlaps = List.of();
    private volatile Map<String, byte[]> approved = Map.of();
    private volatile Map<String, byte[]> approvedOriginals = Map.of();
    private Map<String, List<String>> approvedMembers = Map.of();
    private volatile String currentLifecycleModuleId;

    SMBRuntimeV2Dispatcher(Path gameJar, SMBRuntimeMode mode,
            SMBRuntimeExecutionRoute route,
            List<Registration> registrations) {
        this(gameJar, mode, route, registrations, NO_DIAGNOSTICS);
    }

    SMBRuntimeV2Dispatcher(Path gameJar, SMBRuntimeMode mode,
            SMBRuntimeExecutionRoute route,
            List<Registration> registrations, DiagnosticSink diagnosticSink) {
        this.gameJar = requirePath(gameJar);
        this.mode = require(mode, "mode");
        this.route = require(route, "route");
        DiagnosticSink sink = require(diagnosticSink, "diagnosticSink");
        if (registrations == null || registrations.size() > 64) {
            throw new IllegalArgumentException("invalid registrations");
        }

        ArrayList<Registration> accepted = new ArrayList<>();
        LinkedHashSet<String> moduleIds = new LinkedHashSet<>();
        HashMap<String, Integer> chainKeys = new HashMap<>();
        ArrayList<Registration> ordered = new ArrayList<>(registrations);
        ordered.sort((left, right) -> left.descriptor().moduleId()
                .compareTo(right.descriptor().moduleId()));
        for (Registration registration : ordered) {
            SMBRuntimeModuleDescriptorV2 descriptor = registration.descriptor();
            if (!moduleIds.add(descriptor.moduleId())) {
                throw new IllegalStateException(
                        "duplicate protocol 2 module: " + descriptor.moduleId());
            }
            if (!descriptor.supports(mode)) {
                states.put(descriptor.moduleId(), "not_selected_"
                        + mode.name().toLowerCase());
                continue;
            }
            requireImplementationContract(registration);
            if (descriptor.chainMember()) {
                Integer key = chainKey(registration.module());
                if (key == null) {
                    states.put(descriptor.moduleId(),
                            "rejected_chain_contract");
                    reportError(sink, descriptor.moduleId(),
                            "chain_contract_invalid",
                            "acceptsTransformedInput");
                    continue;
                }
                chainKeys.put(descriptor.moduleId(), key);
            }
            accepted.add(registration);
        }
        accepted.sort(chainComparator(chainKeys));

        LinkedHashMap<String, List<String>> chains = new LinkedHashMap<>();
        LinkedHashMap<String, String> legacyOwners = new LinkedHashMap<>();
        LinkedHashMap<String, Registration> byId = new LinkedHashMap<>();
        for (Registration registration : accepted) {
            SMBRuntimeModuleDescriptorV2 descriptor = registration.descriptor();
            String moduleId = descriptor.moduleId();
            boolean chainMember = chainKeys.containsKey(moduleId);
            for (String target : descriptor.targets()) {
                if (!chainMember) {
                    String owner = legacyOwners.putIfAbsent(target, moduleId);
                    if (owner != null) {
                        throw new IllegalStateException(
                                "protocol 2 target " + target + " owned by "
                                        + owner + " and " + moduleId);
                    }
                }
                chains.computeIfAbsent(target, ignored -> new ArrayList<>())
                        .add(moduleId);
                if (chains.size() > MAX_TARGETS) {
                    throw new IllegalStateException(
                            "protocol 2 target limit exceeded");
                }
            }
            states.put(moduleId, "selected");
            services.put(moduleId, new ScopedServices(moduleId, sink));
            byId.put(moduleId, registration);
        }
        LinkedHashMap<String, List<String>> frozen = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : chains.entrySet()) {
            frozen.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        selected = List.copyOf(accepted);
        registrationsById = Collections.unmodifiableMap(byId);
        targetChains = Collections.unmodifiableMap(frozen);
    }

    InstallResult preflight(Map<String, byte[]> originalClasses) {
        return preflight(originalClasses, Map.of());
    }

    /**
     * Preflight where some leaves did not sign the input bytes of some of
     * their targets. A chain-shared target keeps one input for every owner;
     * a leaf listed in {@code unlistedTargets} for a target is proven as if
     * that target were missing, so it fails alone while the owners that
     * signed the bytes are proven and composed on them.
     */
    InstallResult preflight(Map<String, byte[]> originalClasses,
            Map<String, Set<String>> unlistedTargets) {
        LinkedHashMap<String, List<byte[]>> inputs = new LinkedHashMap<>();
        if (originalClasses != null) {
            for (Map.Entry<String, byte[]> entry : originalClasses.entrySet()) {
                if (entry.getValue() != null) {
                    inputs.put(entry.getKey(), List.of(entry.getValue()));
                }
            }
        }
        LinkedHashMap<String, Map<String, List<Admission>>> admissions =
                new LinkedHashMap<>();
        if (unlistedTargets != null) {
            for (Map.Entry<String, Set<String>> entry
                    : unlistedTargets.entrySet()) {
                LinkedHashMap<String, List<Admission>> byTarget =
                        new LinkedHashMap<>();
                for (String target : entry.getValue()) {
                    byTarget.put(target, List.of(Admission.NONE));
                }
                admissions.put(entry.getKey(), byTarget);
            }
        }
        return preflightCandidates(inputs, admissions);
    }

    /**
     * Preflight over every candidate input of every target. {@code inputs}
     * lists the candidates of a target, base first; {@code admissions} says,
     * per leaf and target, how the leaf takes each candidate, aligned with
     * that list. A leaf without an entry for a target takes the base as
     * {@link Admission#SIGNED} and nothing else. A leaf fails its preflight
     * when it cannot take any candidate of one of its targets, or when it
     * fails on bytes it signed.
     */
    InstallResult preflightCandidates(Map<String, List<byte[]>> inputs,
            Map<String, Map<String, List<Admission>>> admissions) {
        if (!preflightAttempted.compareAndSet(false, true)) {
            throw new IllegalStateException("protocol 2 preflight is one-shot");
        }
        Map<String, Map<String, List<Admission>>> admitted = admissions == null
                ? Map.of() : admissions;
        LinkedHashMap<String, byte[]> variants = new LinkedHashMap<>();
        LinkedHashMap<String, List<String>> byTarget = new LinkedHashMap<>();
        if (inputs != null) {
            for (Map.Entry<String, List<byte[]>> entry : inputs.entrySet()) {
                ArrayList<String> keys = new ArrayList<>();
                List<byte[]> candidates = entry.getValue() == null
                        ? List.of() : entry.getValue();
                for (int index = 0; index < candidates.size(); index++) {
                    byte[] bytes = candidates.get(index);
                    String key = variantKey(entry.getKey(), index);
                    keys.add(key);
                    variants.put(key, bytes == null ? new byte[0] : bytes.clone());
                }
                byTarget.put(entry.getKey(), List.copyOf(keys));
            }
        }
        synchronized (this) {
            variantInputs = Collections.unmodifiableMap(variants);
            variantsByTarget = Collections.unmodifiableMap(byTarget);
        }
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        for (Registration registration : selected) {
            String moduleId = registration.descriptor().moduleId();
            SMBRuntimeModuleContext context = new SMBRuntimeModuleContext(
                    gameJar, mode, route, services.get(moduleId));
            currentLifecycleModuleId = moduleId;
            try {
                states.put(moduleId, "preparing");
                registration.module().prepare(context);
                if (consumePrematureTargetLoad(moduleId)) {
                    rejectPrematureLoad(moduleId, "preflight");
                } else {
                    contexts.put(moduleId, context);
                    candidates.add(moduleId);
                }
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                if (consumePrematureTargetLoad(moduleId)) {
                    rejectPrematureLoad(moduleId, "preflight");
                } else {
                    states.put(moduleId, "rejected_preflight");
                    services.get(moduleId).error("preflight_failed",
                            describe(throwable));
                }
            } finally {
                currentLifecycleModuleId = null;
            }
        }
        provePreparedAlone(candidates, admitted);
        ChainRun run = composeAll(candidates, false);
        synchronized (this) {
            for (String moduleId : run.members()) {
                Registration registration = registrationsById.get(moduleId);
                prepared.put(moduleId, registration.module());
                states.put(moduleId, "prepared_"
                        + mode.name().toLowerCase());
                services.get(moduleId).event("module_prepared",
                        "targets", Integer.toString(
                                registration.descriptor().targets().size()));
            }
            stageChains(run);
        }
        for (String overlap : run.overlaps()) {
            String[] parts = overlap.split("#", 3);
            String[] owners = parts[2].split(",");
            services.get(owners[owners.length - 1]).event(
                    "chain_method_overlap", "target", parts[0],
                    "method", parts[1], "modules", parts[2]);
        }
        return preparedSnapshot();
    }

    InstallResult activatePrepared() {
        if (!preflightAttempted.get()) {
            throw new IllegalStateException("protocol 2 preflight not run");
        }
        if (!activationAttempted.compareAndSet(false, true)) {
            throw new IllegalStateException("protocol 2 activation is one-shot");
        }
        List<Map.Entry<String, SMBRuntimeModule>> candidates;
        synchronized (this) {
            candidates = new ArrayList<>(prepared.entrySet());
        }
        for (Map.Entry<String, SMBRuntimeModule> entry : candidates) {
            String moduleId = entry.getKey();
            SMBRuntimeModule module = entry.getValue();
            ArrayList<Disable> disabled = new ArrayList<>();
            currentLifecycleModuleId = moduleId;
            try {
                activateOne(moduleId, module, disabled);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                synchronized (this) {
                    removePrepared(moduleId);
                    if (consumePrematureTargetLoad(moduleId)) {
                        states.put(moduleId,
                                "rejected_target_loaded_during_activation");
                        services.get(moduleId).error(
                                "target_loaded_during_activation",
                                "activate");
                    } else {
                        states.put(moduleId, "rejected_activation");
                        services.get(moduleId).error("activation_failed",
                                throwable.getClass().getName());
                    }
                    settle(moduleId, disabled);
                }
            } finally {
                currentLifecycleModuleId = null;
            }
            disableAll(disabled);
        }
        return snapshot();
    }

    private void activateOne(String moduleId, SMBRuntimeModule module,
            List<Disable> disabled) throws Exception {
        synchronized (this) {
            if (!prepared.containsKey(moduleId)) {
                return;
            }
            if (consumePrematureTargetLoad(moduleId)) {
                removePrepared(moduleId);
                states.put(moduleId,
                        "rejected_target_loaded_during_activation");
                services.get(moduleId).error(
                        "target_loaded_during_activation", "before_activate");
                settle(moduleId, disabled);
                return;
            }
            states.put(moduleId, "activating");
        }
        module.activate(contexts.get(moduleId));
        boolean activated;
        synchronized (this) {
            if (consumePrematureTargetLoad(moduleId)) {
                removePrepared(moduleId);
                states.put(moduleId,
                        "rejected_target_loaded_during_activation");
                services.get(moduleId).error(
                        "target_loaded_during_activation", moduleId);
            } else {
                active.put(moduleId, module);
                prepared.remove(moduleId);
                contexts.remove(moduleId);
                states.put(moduleId, "active_"
                        + mode.name().toLowerCase());
                services.get(moduleId).event("module_active");
            }
            settle(moduleId, disabled);
            activated = active.containsKey(moduleId);
        }
        if (activated) {
            exposeActiveModule(moduleId, module);
        }
    }

    byte[] transformClass(String internalName, byte[] original) {
        return transformClass(internalName, original, true);
    }

    private byte[] transformClass(String internalName, byte[] original,
            boolean supportedLoader) {
        if (!preflightAttempted.get()) {
            throw new IllegalStateException("protocol 2 preflight not run");
        }
        ArrayList<Disable> disabled = new ArrayList<>();
        byte[] result = null;
        Boolean outer = CLASS_LOAD.get();
        CLASS_LOAD.set(Boolean.TRUE);
        try {
            synchronized (this) {
                if (supportedLoader) {
                    result = definedBytes(internalName, original, disabled);
                } else {
                    disableActiveOwners(internalName, "rejected_foreign_game_loader",
                            "foreign_game_loader", "foreign-game-loader", disabled);
                    noteDefinition(internalName, List.of(), disabled);
                    definedTargets.add(internalName);
                }
            }
            disableAll(disabled);
        } finally {
            if (outer == null) {
                CLASS_LOAD.remove();
            } else {
                CLASS_LOAD.set(outer);
            }
        }
        return result;
    }

    /** Body of {@link #transformClass}, called with the lock held. */
    private byte[] definedBytes(String internalName, byte[] original,
            List<Disable> disabled) {
        try {
            return definedBytesNow(internalName, original, disabled);
        } finally {
            definedTargets.add(internalName);
        }
    }

    private byte[] definedBytesNow(String internalName, byte[] original,
            List<Disable> disabled) {
        List<String> keys = variantsByTarget.getOrDefault(internalName,
                List.of(internalName));
        boolean published = false;
        for (String key : keys) {
            if (approved.containsKey(key)) {
                published = true;
                break;
            }
        }
        if (!published) {
            // On the instrumentation route every class the JVM defines
            // passes here; only a declared target loaded before its owners
            // are published counts against the active lifecycle.
            if (targetChains.containsKey(internalName)) {
                noteDefinition(internalName, List.of(), disabled);
                noteTargetLoadDuringActivation(internalName);
            }
            return null;
        }
        String matched = null;
        if (original != null) {
            for (String key : keys) {
                byte[] expected = variantInputs.get(key);
                if (expected != null && Arrays.equals(original, expected)) {
                    matched = key;
                    break;
                }
            }
        }
        if (matched == null) {
            failChain(internalName, disabled);
            noteDefinition(internalName, List.of(), disabled);
            return null;
        }
        List<String> admittedMembers = stagedChains.getOrDefault(matched,
                List.of());
        LinkedHashSet<String> unaccepted = new LinkedHashSet<>();
        for (String owner : targetChains.getOrDefault(internalName, List.of())) {
            if (active.containsKey(owner) && !admittedMembers.contains(owner)) {
                unaccepted.add(owner);
            }
        }
        if (!unaccepted.isEmpty()) {
            failOwners(internalName, unaccepted,
                    "rejected_runtime_input_unaccepted",
                    "runtime_input_unaccepted", "runtime-input-unaccepted",
                    disabled, true);
        }
        byte[] output = approved.get(matched);
        if (output == null) {
            noteDefinition(internalName, List.of(), disabled);
            return null;
        }
        noteDefinition(internalName, approvedMembers.getOrDefault(
                matched, List.of()), disabled);
        return output.clone();
    }

    /**
     * Called with the lock held when the JVM defines a declared target with
     * the transforms of {@code included}. An owner whose transform is not in
     * those bytes must never end active: one still waiting for activation is
     * refused when its turn comes, and an active one is disabled at once.
     */
    private void noteDefinition(String target, List<String> included,
            List<Disable> disabled) {
        LinkedHashSet<String> lost = new LinkedHashSet<>();
        for (String owner : targetChains.getOrDefault(target, List.of())) {
            if (included.contains(owner)) {
                continue;
            }
            if (active.containsKey(owner)) {
                lost.add(owner);
            } else if (prepared.containsKey(owner)
                    && prematureTargetLoads.add(owner)) {
                // Nothing is reported from inside a class load; the event is
                // emitted on the lifecycle thread when the owner is refused.
                prematureDefinitions.putIfAbsent(owner, new String[] {
                    target, String.join(",", included)});
            }
        }
        if (!lost.isEmpty()) {
            failOwners(target, lost, "rejected_target_loaded_during_activation",
                    "target_loaded_during_activation",
                    "target-defined-without-module", disabled, false);
        }
    }

    boolean noteTargetLoadDuringActivation(String internalName) {
        if (internalName == null || internalName.isBlank()) {
            return false;
        }
        synchronized (this) {
            String offender = currentLifecycleModuleId;
            if (offender != null) {
                if (services.containsKey(offender)) {
                    prematureTargetLoads.add(offender);
                    return true;
                }
                return false;
            }
            boolean noted = false;
            for (String owner : targetChains.getOrDefault(
                    internalName, List.of())) {
                if (services.containsKey(owner)) {
                    prematureTargetLoads.add(owner);
                    noted = true;
                }
            }
            return noted;
        }
    }

    private synchronized boolean consumePrematureTargetLoad(String moduleId) {
        if (moduleId == null || !prematureTargetLoads.remove(moduleId)) {
            return false;
        }
        String[] definition = prematureDefinitions.remove(moduleId);
        if (definition != null) {
            services.get(moduleId).event("target_defined_without_module",
                    "target", definition[0], "modules", definition[1]);
        }
        return true;
    }

    @Override
    public byte[] transform(Module module, ClassLoader loader,
            String className, Class<?> classBeingRedefined,
            ProtectionDomain protectionDomain, byte[] classfileBuffer)
            throws IllegalClassFormatException {
        if (className == null || !targetChains.containsKey(className)) {
            return null;
        }
        return transformClass(className, classfileBuffer,
                loader != null && loader == ClassLoader.getSystemClassLoader());
    }

    synchronized boolean hasPreparedTargets() {
        return !staged.isEmpty();
    }

    void exposeLua(Object exposer) {
        if (exposer == null) {
            throw new IllegalArgumentException("null Lua exposer");
        }
        List<Map.Entry<String, SMBRuntimeModule>> modules;
        synchronized (this) {
            luaExposed.computeIfAbsent(exposer,
                    ignored -> new LinkedHashSet<>());
            modules = new ArrayList<>(active.entrySet());
        }
        for (Map.Entry<String, SMBRuntimeModule> entry : modules) {
            exposeOne(exposer, entry.getKey(), entry.getValue());
        }
    }

    synchronized InstallResult rejectAlreadyLoadedTargets(
            Set<String> loadedInternalNames) {
        Set<String> loaded = loadedInternalNames == null
                ? Set.of() : Set.copyOf(loadedInternalNames);
        LinkedHashMap<String, String> rejected = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : stagedChains.entrySet()) {
            String target = targetOf(entry.getKey());
            if (loaded.contains(target)) {
                for (String owner : entry.getValue()) {
                    if (prepared.containsKey(owner)) {
                        rejected.putIfAbsent(owner, target);
                    }
                }
            }
        }
        if (rejected.isEmpty()) {
            return preparedSnapshot();
        }
        for (Map.Entry<String, String> entry : rejected.entrySet()) {
            String moduleId = entry.getKey();
            removePrepared(moduleId);
            states.put(moduleId, "rejected_target_already_loaded");
            issueTargets.put(moduleId, entry.getValue());
            services.get(moduleId).error("target_already_loaded", moduleId);
        }
        LinkedHashSet<String> remaining = new LinkedHashSet<>();
        for (Registration registration : selected) {
            String moduleId = registration.descriptor().moduleId();
            if (prepared.containsKey(moduleId)) {
                remaining.add(moduleId);
            }
        }
        stageChains(composeAll(remaining, true));
        return preparedSnapshot();
    }

    /**
     * Targets already defined when the Runtime registered (another startup
     * agent loaded them first). Their owners stay prepared; after activation
     * the host retransforms each such class with the bytes this dispatcher
     * returns from {@link #transformClass}, and calls
     * {@link #rejectLoadedTarget} when the JVM refuses it.
     *
     * @return the staged targets among {@code loadedInternalNames}
     */
    synchronized Set<String> deferLoadedTargets(Set<String> loadedInternalNames) {
        Set<String> loaded = loadedInternalNames == null
                ? Set.of() : Set.copyOf(loadedInternalNames);
        LinkedHashSet<String> deferred = new LinkedHashSet<>();
        for (String key : stagedChains.keySet()) {
            String target = targetOf(key);
            if (loaded.contains(target)) {
                deferred.add(target);
            }
        }
        for (String target : deferred) {
            if (lateTargets.add(target)) {
                for (String owner : ownersOf(target)) {
                    services.get(owner).event("target_loaded_before_runtime",
                            "target", target);
                }
            }
        }
        return Collections.unmodifiableSet(deferred);
    }

    /** Every target a selected leaf declared. */
    Set<String> declaredTargets() {
        return targetChains.keySet();
    }

    /** Targets handed to {@link #deferLoadedTargets} that still await retransformation. */
    synchronized Set<String> lateTargets() {
        return Set.copyOf(lateTargets);
    }

    /**
     * Retransformation of a target that was already defined when the
     * Runtime started: the bytes it was defined with pick the candidate as
     * at definition. The JVM only accepts new method bodies on a defined
     * class, so an output that changes anything else (class flags, super
     * class, interfaces, a field or method, a signature or modifier, nest or
     * record attributes) is refused here with its reason, every active
     * owner of the target is disabled as
     * {@code rejected_target_already_loaded}, and the class keeps its bytes.
     */
    byte[] transformLoaded(String internalName, byte[] current) {
        if (!preflightAttempted.get()) {
            throw new IllegalStateException("protocol 2 preflight not run");
        }
        ArrayList<Disable> disabled = new ArrayList<>();
        byte[] result;
        Boolean outer = CLASS_LOAD.get();
        CLASS_LOAD.set(Boolean.TRUE);
        try {
            synchronized (this) {
                byte[] input = loadedInput(internalName, current);
                if (input == null) {
                    for (String owner : ownersOf(internalName)) {
                        if (active.containsKey(owner)) {
                            services.get(owner).event(
                                    "target_retransform_refused",
                                    "target", internalName,
                                    "detail", "no_unique_candidate");
                        }
                    }
                    disableActiveOwners(internalName,
                            "rejected_target_already_loaded",
                            "target_already_loaded", "target-already-loaded",
                            disabled);
                    noteDefinition(internalName, List.of(), disabled);
                    definedTargets.add(internalName);
                    result = null;
                } else {
                    result = definedBytes(internalName, input, disabled);
                }
                String change = result == null ? null
                        : retransformChange(current, result);
                if (change != null) {
                    for (String owner : ownersOf(internalName)) {
                        if (active.containsKey(owner)) {
                            services.get(owner).event(
                                    "target_retransform_refused",
                                    "target", internalName,
                                    "detail", "shape_changed:" + change);
                        }
                    }
                    disableActiveOwners(internalName,
                            "rejected_target_already_loaded",
                            "target_already_loaded", "target-already-loaded",
                            disabled);
                    result = null;
                }
            }
            disableAll(disabled);
        } finally {
            if (outer == null) {
                CLASS_LOAD.remove();
            } else {
                CLASS_LOAD.set(outer);
            }
        }
        return result;
    }

    /**
     * The candidate a class already defined before the Runtime came from.
     * When no agent able to retransform changed the class at its definition,
     * the JVM keeps no copy of the defined bytes and hands a retransformation
     * a class file rebuilt from memory: same members and code, another
     * constant pool layout. Exact bytes still win; otherwise the one
     * candidate with the same class header, fields, method flags and
     * symbolic code (constant-pool layout and encoding ignored) stands for
     * it, and the output is the chain on that candidate's own bytes. The
     * code of every method is compared: normalized instructions, references
     * by owner, name and descriptor, branch and switch targets and exception
     * ranges. No or several such candidates return {@code null}: the class
     * is left untouched and its active owners are refused by name.
     */
    private byte[] loadedInput(String internalName, byte[] current) {
        if (current == null) {
            return null;
        }
        List<String> keys = variantsByTarget.getOrDefault(internalName, List.of());
        for (String key : keys) {
            if (Arrays.equals(current, variantInputs.get(key))) {
                return current;
            }
        }
        String found = null;
        for (String key : keys) {
            byte[] candidate = variantInputs.get(key);
            if (candidate != null && candidate.length > 0
                    && changedMembers(current, candidate).isEmpty()) {
                if (found != null) {
                    return null;
                }
                found = key;
            }
        }
        if (found == null) {
            return null;
        }
        for (String owner : ownersOf(internalName)) {
            services.get(owner).event("target_loaded_input_matched",
                    "target", internalName, "input",
                    Integer.toString(variantIndex(found)), "by", "symbolic");
        }
        return variantInputs.get(found);
    }

    /**
     * What a retransformation from {@code before} to {@code after} would
     * change besides method bodies, or {@code null} when nothing.
     */
    static String retransformChange(byte[] before, byte[] after) {
        try {
            ClassModel left = ClassFile.of().parse(before);
            ClassModel right = ClassFile.of().parse(after);
            if (left.flags().flagsMask() != right.flags().flagsMask()) {
                return "class_flags";
            }
            if (!left.thisClass().asInternalName().equals(
                    right.thisClass().asInternalName())) {
                return "class_name";
            }
            String leftSuper = left.superclass().map(
                    entry -> entry.asInternalName()).orElse("");
            String rightSuper = right.superclass().map(
                    entry -> entry.asInternalName()).orElse("");
            if (!leftSuper.equals(rightSuper)) {
                return "superclass";
            }
            if (!classNames(left.interfaces()).equals(
                    classNames(right.interfaces()))) {
                return "interfaces";
            }
            if (!fieldShapes(left).equals(fieldShapes(right))) {
                return "fields";
            }
            if (!methodShapes(left).equals(methodShapes(right))) {
                return "methods";
            }
            if (!shapeAttributes(left).equals(shapeAttributes(right))) {
                return "nest_or_record";
            }
            return null;
        } catch (RuntimeException exception) {
            return "unreadable";
        }
    }

    private static List<String> classNames(List<ClassEntry> entries) {
        ArrayList<String> names = new ArrayList<>();
        for (ClassEntry entry : entries) {
            names.add(entry.asInternalName());
        }
        return names;
    }

    private static Set<String> fieldShapes(ClassModel model) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (FieldModel field : model.fields()) {
            result.add(field.fieldName().stringValue() + ":"
                    + field.fieldType().stringValue() + ":"
                    + field.flags().flagsMask());
        }
        return result;
    }

    private static Set<String> methodShapes(ClassModel model) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (MethodModel method : model.methods()) {
            result.add(method.methodName().stringValue() + ":"
                    + method.methodType().stringValue() + ":"
                    + method.flags().flagsMask());
        }
        return result;
    }

    private static List<String> shapeAttributes(ClassModel model) {
        ArrayList<String> result = new ArrayList<>();
        model.findAttribute(java.lang.classfile.Attributes.nestHost())
                .ifPresent(nest -> result.add("host:"
                        + nest.nestHost().asInternalName()));
        model.findAttribute(java.lang.classfile.Attributes.nestMembers())
                .ifPresent(nest -> result.add("members:"
                        + classNames(nest.nestMembers())));
        model.findAttribute(java.lang.classfile.Attributes.permittedSubclasses())
                .ifPresent(permitted -> result.add("permitted:"
                        + classNames(permitted.permittedSubclasses())));
        model.findAttribute(java.lang.classfile.Attributes.record())
                .ifPresent(record -> result.add("record:"
                        + record.components().size()));
        return result;
    }

    /** Whether any variant of {@code target} has an output published now. */
    synchronized boolean hasPublishedOutput(String target) {
        for (String key : variantsByTarget.getOrDefault(target, List.of(target))) {
            if (approved.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The JVM refused the retransformation of a target that was already
     * defined when the Runtime started: every active owner is disabled as
     * {@code rejected_target_already_loaded}.
     */
    void rejectLoadedTarget(String target, String detail) {
        ArrayList<Disable> disabled = new ArrayList<>();
        synchronized (this) {
            for (String owner : ownersOf(target)) {
                if (active.containsKey(owner)) {
                    services.get(owner).event("target_retransform_refused",
                            "target", target, "detail",
                            detail == null ? "" : detail);
                }
            }
            disableActiveOwners(target, "rejected_target_already_loaded",
                    "target_already_loaded", "target-already-loaded", disabled);
        }
        disableAll(disabled);
    }

    /** Leaf id to the target its last refusal or disable was about. */
    synchronized Map<String, String> issueTargets() {
        return Map.copyOf(issueTargets);
    }

    synchronized InstallResult snapshot() {
        return snapshotWithTargets(approved.keySet());
    }

    /**
     * Ordered chain members that contribute to each prepared target, for the
     * first staged candidate of the target (the game bytes when staged).
     */
    synchronized Map<String, List<String>> preparedChains() {
        LinkedHashMap<String, List<String>> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : stagedChains.entrySet()) {
            result.putIfAbsent(targetOf(entry.getKey()), entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    /** Ordered chain members of every staged candidate of {@code target}, by candidate index. */
    synchronized Map<Integer, List<String>> preparedVariantChains(String target) {
        LinkedHashMap<Integer, List<String>> result = new LinkedHashMap<>();
        List<String> keys = variantsByTarget.getOrDefault(target, List.of());
        for (int index = 0; index < keys.size(); index++) {
            List<String> chain = stagedChains.get(keys.get(index));
            if (chain != null) {
                result.put(index, chain);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /** Overlap warnings, as {@code target#method#moduleA,moduleB}. */
    synchronized List<String> chainOverlaps() {
        return chainOverlaps;
    }

    List<String> events(String moduleId) {
        ScopedServices scoped = services.get(moduleId);
        return scoped == null ? List.of() : scoped.events();
    }

    List<String> errors(String moduleId) {
        ScopedServices scoped = services.get(moduleId);
        return scoped == null ? List.of() : scoped.errors();
    }

    synchronized boolean claimsModule(String moduleId) {
        return moduleId != null && services.containsKey(moduleId);
    }

    boolean setEnabled(String moduleId, boolean enabled, String source) {
        SMBRuntimeModule module;
        synchronized (this) {
            module = active.get(moduleId);
        }
        if (module == null) {
            return false;
        }
        try {
            boolean current = module.setEnabled(enabled,
                    source == null ? "" : source);
            services.get(moduleId).event("module_activation_changed",
                    "enabled", Boolean.toString(current));
            return current;
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            synchronized (this) {
                states.put(moduleId, "failed_activation_control");
            }
            services.get(moduleId).error("activation_control_failed",
                    throwable.getClass().getName());
            return false;
        }
    }

    /**
     * Hands instrumentation to every active leaf whose signed descriptor
     * carries the instrumentation capability and that implements the
     * optional consumer interface. One failing leaf never affects another.
     *
     * @return the module ids that accepted the instrumentation
     */
    List<String> grantInstrumentation(Instrumentation instrumentation) {
        if (instrumentation == null) {
            throw new IllegalArgumentException("null instrumentation");
        }
        LinkedHashMap<String, SMBRuntimeModuleDescriptorV2> descriptors =
                new LinkedHashMap<>();
        for (Registration registration : selected) {
            descriptors.put(registration.descriptor().moduleId(),
                    registration.descriptor());
        }
        List<Map.Entry<String, SMBRuntimeModule>> modules;
        synchronized (this) {
            modules = new ArrayList<>(active.entrySet());
        }
        List<String> granted = new ArrayList<>();
        for (Map.Entry<String, SMBRuntimeModule> entry : modules) {
            String moduleId = entry.getKey();
            SMBRuntimeModule module = entry.getValue();
            SMBRuntimeModuleDescriptorV2 descriptor = descriptors.get(moduleId);
            boolean capable = descriptor != null
                    && descriptor.capabilities().contains(
                            SMBRuntimeInstrumentationConsumer.CAPABILITY);
            boolean consumer = module
                    instanceof SMBRuntimeInstrumentationConsumer;
            if (!capable) {
                if (consumer) {
                    services.get(moduleId).event(
                            "module_instrumentation_withheld",
                            "reason", "capability_not_signed");
                }
                continue;
            }
            if (!consumer) {
                services.get(moduleId).event(
                        "module_instrumentation_withheld",
                        "reason", "consumer_contract_absent");
                continue;
            }
            try {
                ((SMBRuntimeInstrumentationConsumer) module)
                        .acceptInstrumentation(instrumentation);
                services.get(moduleId).event("module_instrumentation_granted");
                granted.add(moduleId);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                synchronized (this) {
                    states.put(moduleId, "failed_instrumentation_grant");
                }
                services.get(moduleId).error("instrumentation_grant_failed",
                        throwable.getClass().getName());
            }
        }
        return List.copyOf(granted);
    }

    /** Active leaves whose signed descriptor asks for instrumentation. */
    List<String> activeInstrumentationModules() {
        Set<String> capable = new LinkedHashSet<>();
        for (Registration registration : selected) {
            if (registration.descriptor().capabilities().contains(
                    SMBRuntimeInstrumentationConsumer.CAPABILITY)) {
                capable.add(registration.descriptor().moduleId());
            }
        }
        List<String> result = new ArrayList<>();
        synchronized (this) {
            for (String moduleId : active.keySet()) {
                if (capable.contains(moduleId)) {
                    result.add(moduleId);
                }
            }
        }
        return List.copyOf(result);
    }

    synchronized String enabledSummary() {
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, SMBRuntimeModule> entry : active.entrySet()) {
            if (!result.isEmpty()) {
                result.append(',');
            }
            result.append(entry.getKey()).append('=');
            try {
                result.append(entry.getValue().isEnabled());
            } catch (Throwable ignored) {
                result.append("error");
            }
        }
        return result.toString();
    }

    private synchronized InstallResult preparedSnapshot() {
        return snapshotWithTargets(staged.keySet());
    }

    private InstallResult snapshotWithTargets(Set<String> keys) {
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (String key : keys) {
            targets.add(targetOf(key));
        }
        return new InstallResult(
                Collections.unmodifiableMap(new LinkedHashMap<>(states)),
                Collections.unmodifiableSet(new LinkedHashSet<>(active.keySet())),
                Collections.unmodifiableSet(targets));
    }

    /**
     * Runs every prepared leaf alone against each candidate it may take,
     * exactly as a single owner would. A leaf that fails on bytes it signed
     * is rejected as before. A structural candidate the leaf's transform
     * does not apply to is only dropped for that leaf. A target for which
     * the leaf keeps no candidate counts as missing for it.
     */
    private void provePreparedAlone(LinkedHashSet<String> candidates,
            Map<String, Map<String, List<Admission>>> admissions) {
        HashSet<String> verifiedOriginals = new HashSet<>();
        for (String moduleId : new ArrayList<>(candidates)) {
            Registration registration = registrationsById.get(moduleId);
            Map<String, List<Admission>> moduleAdmissions =
                    admissions.getOrDefault(moduleId, Map.of());
            LinkedHashMap<String, byte[]> outputs = new LinkedHashMap<>();
            LinkedHashSet<String> structural = new LinkedHashSet<>();
            long leafBytes = 0L;
            String currentTarget = null;
            currentLifecycleModuleId = moduleId;
            try {
                for (String target : registration.descriptor().targets()) {
                    currentTarget = target;
                    List<String> keys = variantsByTarget.getOrDefault(
                            target, List.of());
                    List<Admission> admitted = moduleAdmissions.get(target);
                    boolean present = false;
                    boolean taken = false;
                    String structuralFailure = null;
                    int notTaken = -1;
                    for (int index = 0; index < keys.size(); index++) {
                        String key = keys.get(index);
                        byte[] source = variantInputs.get(key);
                        if (source == null || source.length == 0) {
                            continue;
                        }
                        present = true;
                        Admission admission = admission(admitted, index);
                        if (admission == Admission.NONE) {
                            if (notTaken < 0) {
                                notTaken = index;
                            }
                            continue;
                        }
                        byte[] output;
                        try {
                            if (!verifiedOriginals.contains(key)) {
                                requireOriginal(target, source);
                                verifiedOriginals.add(key);
                            }
                            output = applyStep(registration.module(),
                                    target, source);
                        } catch (Throwable throwable) {
                            rethrowFatal(throwable);
                            if (admission != Admission.STRUCTURAL) {
                                throw throwable;
                            }
                            structuralFailure = describe(throwable);
                            services.get(moduleId).event(
                                    "target_input_refused", "target", target,
                                    "input", Integer.toString(index),
                                    "reason", "structural_point_missing",
                                    "detail", structuralFailure);
                            if (notTaken < 0) {
                                notTaken = index;
                            }
                            continue;
                        }
                        leafBytes += output.length;
                        if (leafBytes > MAX_LEAF_BYTES) {
                            throw new IllegalStateException(
                                    "protocol 2 transform byte limit exceeded");
                        }
                        outputs.put(key, output);
                        if (admission == Admission.STRUCTURAL) {
                            structural.add(key);
                            services.get(moduleId).event(
                                    "target_input_structural", "target",
                                    target, "input", Integer.toString(index));
                        }
                        taken = true;
                    }
                    if (!taken) {
                        if (structuralFailure != null) {
                            throw new TargetRefusal(target,
                                    "rejected_target_point_missing",
                                    "target_point_missing",
                                    target + ": " + structuralFailure);
                        }
                        throw new TargetRefusal(target, present
                                ? "rejected_target_source_unlisted"
                                : "rejected_preflight", "preflight_failed",
                                "IllegalStateException: missing preflight target: "
                                        + target);
                    }
                    if (notTaken >= 0) {
                        // All or nothing: a module that could stop when this
                        // candidate is defined would leave its other classes
                        // half patched, so it never starts.
                        throw new TargetRefusal(target, structuralFailure != null
                                ? "rejected_target_point_missing"
                                : "rejected_target_source_unlisted",
                                structuralFailure != null
                                        ? "target_point_missing"
                                        : "target_source_unlisted",
                                target + ": candidate " + notTaken
                                        + " is not taken"
                                        + (structuralFailure != null
                                                ? ": " + structuralFailure : ""));
                    }
                }
                if (consumePrematureTargetLoad(moduleId)) {
                    candidates.remove(moduleId);
                    contexts.remove(moduleId);
                    rejectPrematureLoad(moduleId, "preflight");
                    continue;
                }
                standaloneOutputs.put(moduleId, outputs);
                for (String key : structural) {
                    structuralAdmissions.add(moduleId + VARIANT_SEPARATOR + key);
                }
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                candidates.remove(moduleId);
                contexts.remove(moduleId);
                if (consumePrematureTargetLoad(moduleId)) {
                    rejectPrematureLoad(moduleId, "preflight");
                } else if (throwable instanceof TargetRefusal refusal) {
                    states.put(moduleId, refusal.state);
                    issueTargets.put(moduleId, refusal.target);
                    services.get(moduleId).error(refusal.code, refusal.detail);
                } else {
                    states.put(moduleId, "rejected_preflight");
                    if (currentTarget != null) {
                        issueTargets.put(moduleId, currentTarget);
                    }
                    services.get(moduleId).error("preflight_failed",
                            describe(throwable));
                }
            } finally {
                currentLifecycleModuleId = null;
            }
        }
    }

    private static Admission admission(List<Admission> admitted, int index) {
        if (admitted == null) {
            return index == 0 ? Admission.SIGNED : Admission.NONE;
        }
        if (index >= admitted.size() || admitted.get(index) == null) {
            return Admission.NONE;
        }
        return admitted.get(index);
    }

    /**
     * Composes every candidate chain of every target for the surviving
     * members. The first chain step that fails rejects only that member,
     * after which the whole composition is recomputed without it; a member
     * that only structurally took the failing candidate leaves that
     * candidate instead, and is rejected only when it keeps no candidate of
     * the target.
     */
    private ChainRun composeAll(LinkedHashSet<String> members,
            boolean memberFailure) {
        while (true) {
            LinkedHashMap<String, byte[]> outputs = new LinkedHashMap<>();
            LinkedHashMap<String, List<String>> chains = new LinkedHashMap<>();
            LinkedHashMap<String, List<byte[]>> prefixes =
                    new LinkedHashMap<>();
            LinkedHashSet<String> overlaps = new LinkedHashSet<>();
            StepFailure failure = null;
            String failedKey = null;
            long totalBytes = 0L;
            compose:
            for (Map.Entry<String, List<String>> entry
                    : targetChains.entrySet()) {
                String target = entry.getKey();
                for (String key : variantsByTarget.getOrDefault(
                        target, List.of())) {
                    ArrayList<String> owners = new ArrayList<>();
                    for (String owner : entry.getValue()) {
                        if (members.contains(owner) && takes(owner, key)) {
                            owners.add(owner);
                        }
                    }
                    if (owners.isEmpty()) {
                        continue;
                    }
                    TargetChain composed = composeTarget(key, target, owners,
                            variantInputs.get(key), true);
                    if (composed.failure() != null) {
                        failure = composed.failure();
                        failedKey = key;
                        break compose;
                    }
                    outputs.put(key, composed.output());
                    chains.put(key, composed.applied());
                    prefixes.put(key, composed.prefixes());
                    totalBytes += composed.output().length;
                    for (String overlap : composed.overlaps()) {
                        if (overlaps.size() < MAX_CHAIN_OVERLAPS) {
                            overlaps.add(overlap);
                        }
                    }
                }
            }
            if (failure == null && totalBytes > MAX_TOTAL_BYTES) {
                String last = null;
                for (String member : members) {
                    last = member;
                }
                failure = new StepFailure(last, "rejected_preflight",
                        "preflight_failed",
                        "protocol 2 transform byte limit exceeded", null);
            }
            if (failure == null) {
                return new ChainRun(List.copyOf(members), outputs, chains,
                        List.copyOf(overlaps), prefixes);
            }
            String failedId = failure.moduleId();
            if (failedKey != null && structuralAdmissions.remove(
                    failedId + VARIANT_SEPARATOR + failedKey)) {
                Map<String, byte[]> own = standaloneOutputs.get(failedId);
                own.remove(failedKey);
                services.get(failedId).event("target_input_refused",
                        "target", failure.target(), "input",
                        Integer.toString(variantIndex(failedKey)),
                        "reason", "structural_chain_conflict",
                        "detail", failure.detail());
            }
            members.remove(failedId);
            synchronized (this) {
                removePrepared(failedId);
                if (failure.target() != null) {
                    issueTargets.put(failedId, failure.target());
                }
                if (memberFailure) {
                    states.put(failedId, "rejected_chain_member_failed");
                    services.get(failedId).error(
                            "chain_member_failed", failure.detail());
                } else {
                    states.put(failedId, failure.state());
                    services.get(failedId).error(
                            failure.code(), failure.detail());
                }
            }
        }
    }

    private boolean takes(String moduleId, String key) {
        Map<String, byte[]> own = standaloneOutputs.get(moduleId);
        return own != null && own.containsKey(key);
    }

    private TargetChain composeTarget(String key, String target,
            List<String> owners, byte[] original, boolean collectOverlaps) {
        String first = owners.getFirst();
        if (owners.size() == 1) {
            byte[] alone = standaloneOutputs.get(first).get(key);
            return new TargetChain(alone, List.of(first), null, List.of(),
                    List.of(alone));
        }
        LinkedHashMap<String, LinkedHashSet<String>> changedBy =
                new LinkedHashMap<>();
        ArrayList<String> applied = new ArrayList<>();
        ArrayList<byte[]> prefixes = new ArrayList<>();
        byte[] current = original;
        String previousLifecycle = currentLifecycleModuleId;
        for (String owner : owners) {
            byte[] next;
            if (applied.isEmpty()) {
                next = standaloneOutputs.get(owner).get(key);
            } else {
                currentLifecycleModuleId = owner;
                try {
                    next = applyStep(registrationsById.get(owner).module(),
                            target, current);
                    if (consumePrematureTargetLoad(owner)) {
                        return new TargetChain(null, applied,
                                new StepFailure(owner,
                                        "rejected_target_loaded_during_activation",
                                        "target_loaded_during_activation",
                                        "preflight", target), List.of(),
                                List.of());
                    }
                } catch (Throwable throwable) {
                    rethrowFatal(throwable);
                    if (consumePrematureTargetLoad(owner)) {
                        return new TargetChain(null, applied,
                                new StepFailure(owner,
                                        "rejected_target_loaded_during_activation",
                                        "target_loaded_during_activation",
                                        "preflight", target), List.of(),
                                List.of());
                    }
                    return new TargetChain(null, applied,
                            new StepFailure(owner, "rejected_target_conflict",
                                    "chain_anchor_conflict",
                                    target + " after "
                                            + String.join(",", applied)
                                            + ": " + describe(throwable),
                                    target),
                            List.of(), List.of());
                } finally {
                    currentLifecycleModuleId = previousLifecycle;
                }
            }
            if (collectOverlaps && !Arrays.equals(current, next)) {
                try {
                    for (String member : changedMembers(current, next)) {
                        changedBy.computeIfAbsent(member,
                                ignored -> new LinkedHashSet<>()).add(owner);
                    }
                } catch (Throwable throwable) {
                    // The overlap is only a warning; it never fails the chain.
                    rethrowFatal(throwable);
                }
            }
            current = next;
            applied.add(owner);
            prefixes.add(next);
        }
        ArrayList<String> overlaps = new ArrayList<>();
        for (Map.Entry<String, LinkedHashSet<String>> entry
                : changedBy.entrySet()) {
            if (entry.getValue().size() > 1) {
                overlaps.add(target + "#" + entry.getKey() + "#"
                        + String.join(",", entry.getValue()));
            }
        }
        return new TargetChain(current, List.copyOf(applied), null,
                List.copyOf(overlaps), List.copyOf(prefixes));
    }

    private void stageChains(ChainRun run) {
        LinkedHashMap<String, byte[]> outputs = new LinkedHashMap<>();
        LinkedHashMap<String, byte[]> sources = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : run.outputs().entrySet()) {
            outputs.put(entry.getKey(), entry.getValue());
            sources.put(entry.getKey(), variantInputs.get(entry.getKey()));
        }
        staged = immutableBytes(outputs);
        stagedOriginals = immutableBytes(sources);
        stagedChains = Collections.unmodifiableMap(
                new LinkedHashMap<>(run.chains()));
        LinkedHashMap<String, List<byte[]>> prefixes = new LinkedHashMap<>();
        for (Map.Entry<String, List<byte[]>> entry
                : run.prefixes().entrySet()) {
            ArrayList<byte[]> copies = new ArrayList<>();
            for (byte[] bytes : entry.getValue()) {
                copies.add(bytes.clone());
            }
            prefixes.put(entry.getKey(), Collections.unmodifiableList(copies));
        }
        stagedPrefixes = Collections.unmodifiableMap(prefixes);
        chainOverlaps = run.overlaps();
    }

    /**
     * Key of candidate {@code index} of {@code target}: the target name for
     * the base candidate, the name and the index after a tab otherwise (a
     * tab never appears in a target name).
     */
    static String variantKey(String target, int index) {
        return index == 0 ? target : target + VARIANT_SEPARATOR + index;
    }

    static String targetOf(String key) {
        int separator = key.indexOf(VARIANT_SEPARATOR);
        return separator < 0 ? key : key.substring(0, separator);
    }

    private static int variantIndex(String key) {
        int separator = key.indexOf(VARIANT_SEPARATOR);
        return separator < 0 ? 0 : Integer.parseInt(key.substring(separator + 1));
    }

    /** Every leaf staged on any candidate of {@code target}, in first-seen order. */
    private LinkedHashSet<String> ownersOf(String target) {
        LinkedHashSet<String> owners = new LinkedHashSet<>();
        for (String key : variantsByTarget.getOrDefault(target, List.of(target))) {
            owners.addAll(stagedChains.getOrDefault(key, List.of()));
        }
        return owners;
    }

    /**
     * Called with the lock held when a leaf settles during activation. Every
     * target of the leaf is published again with exactly the chain members
     * that are active now, in chain order. A member's bytes reach the JVM only
     * after its activation succeeded, and a class defined at any later moment
     * carries the transform of every member already active, so the window
     * between the first and the last member of a chain never hands out a class
     * without the transform of an active owner.
     */
    private void settle(String moduleId, List<Disable> disabled) {
        ArrayDeque<String> work = new ArrayDeque<>(targetsOf(moduleId));
        while (!work.isEmpty()) {
            publishActive(work.poll(), work, disabled);
        }
    }

    /**
     * Publishes every candidate of one target with its active members. When
     * they are a prefix of the staged chain, the prefix output computed in
     * preflight is used; when an earlier member fell, the chain is recomposed
     * on the activation thread. A member that no longer composes is disabled,
     * its other targets are published again without it, and every candidate
     * of this target is published again.
     */
    private void publishActive(String target, ArrayDeque<String> work,
            List<Disable> disabled) {
        boolean again = true;
        while (again) {
            again = false;
            for (String key : variantsByTarget.getOrDefault(target,
                    List.of(target))) {
                List<String> chain = stagedChains.get(key);
                byte[] original = stagedOriginals.get(key);
                if (chain == null || original == null) {
                    continue;
                }
                ArrayList<String> members = new ArrayList<>();
                for (String member : chain) {
                    if (active.containsKey(member)) {
                        members.add(member);
                    }
                }
                if (members.isEmpty()) {
                    removeApproved(key);
                    continue;
                }
                List<byte[]> prefixes = stagedPrefixes.get(key);
                TargetChain composed = prefixes != null
                        && prefixes.size() >= members.size()
                        && members.equals(chain.subList(0, members.size()))
                        ? new TargetChain(prefixes.get(members.size() - 1),
                                members, null, List.of(), List.of())
                        : composeTarget(key, target, members, original, false);
                if (composed.failure() == null) {
                    publish(key, composed.output(), original, members);
                    continue;
                }
                String failed = composed.failure().moduleId();
                SMBRuntimeModule module = active.remove(failed);
                discardApproved(failed);
                states.put(failed, "rejected_chain_member_failed");
                issueTargets.put(failed, target);
                services.get(failed).error("chain_member_failed",
                        composed.failure().detail());
                if (module != null) {
                    disabled.add(new Disable(failed, module,
                            "chain-member-failed"));
                }
                for (String other : targetsOf(failed)) {
                    if (!other.equals(target)) {
                        work.add(other);
                    }
                }
                again = true;
                break;
            }
        }
    }

    /**
     * Fails closed when the bytes the JVM offers are none of the candidates
     * the chains were proven on. Every active owner of the target is
     * disabled; another chain they shared keeps working as
     * {@link #failOwners} says.
     */
    private void failChain(String target, List<Disable> disabled) {
        disableActiveOwners(target, "rejected_runtime_input_mismatch",
                "runtime_input_mismatch", "runtime-input-mismatch", disabled);
    }

    private void disableActiveOwners(String target, String state, String code,
            String reason, List<Disable> disabled) {
        LinkedHashSet<String> owners = new LinkedHashSet<>();
        for (String member : ownersOf(target)) {
            if (active.containsKey(member)) {
                owners.add(member);
            }
        }
        if (!owners.isEmpty()) {
            failOwners(target, owners, state, code, reason, disabled, false);
        }
    }

    /**
     * Disables {@code owners} of {@code target} with the given state. Another
     * chain they shared keeps working when its survivors need no new
     * transform on the class-loading thread: a single survivor keeps its
     * proven standalone output, and survivors that are exactly the first
     * members of the staged chain keep the prefix output proven in preflight.
     * Any other set of two or more survivors is disabled as well
     * ({@code rejected_chain_member_failed}), never recomposed here. The
     * candidates of {@code target} itself are published again only when
     * {@code republishTarget} is set (the class is being defined from one of
     * them right now).
     */
    private void failOwners(String target, Set<String> owners,
            String ownerState, String ownerCode, String ownerReason,
            List<Disable> disabled, boolean republishTarget) {
        LinkedHashSet<String> closure = new LinkedHashSet<>(owners);
        LinkedHashMap<String, String> cutAt = new LinkedHashMap<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, List<String>> entry
                    : stagedChains.entrySet()) {
                if (Collections.disjoint(entry.getValue(), closure)
                        || definedTargets.contains(targetOf(entry.getKey()))) {
                    continue;
                }
                ArrayList<String> survivors = new ArrayList<>();
                for (String member : entry.getValue()) {
                    if (active.containsKey(member)
                            && !closure.contains(member)) {
                        survivors.add(member);
                    }
                }
                if (survivors.size() > 1
                        && stagedPrefix(entry.getKey(), survivors) == null) {
                    for (String survivor : survivors) {
                        cutAt.putIfAbsent(survivor, targetOf(entry.getKey()));
                    }
                    closure.addAll(survivors);
                    grew = true;
                }
            }
        }
        LinkedHashMap<String, List<String>> republish = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : stagedChains.entrySet()) {
            if (Collections.disjoint(entry.getValue(), closure)) {
                continue;
            }
            ArrayList<String> survivors = new ArrayList<>();
            for (String member : entry.getValue()) {
                if (active.containsKey(member) && !closure.contains(member)) {
                    survivors.add(member);
                }
            }
            if (!survivors.isEmpty()) {
                republish.put(entry.getKey(), List.copyOf(survivors));
            }
        }
        for (String moduleId : closure) {
            boolean owner = owners.contains(moduleId);
            SMBRuntimeModule module = active.remove(moduleId);
            discardApproved(moduleId);
            String piece = owner ? target : cutAt.getOrDefault(moduleId, target);
            states.put(moduleId, owner
                    ? ownerState : "rejected_chain_member_failed");
            issueTargets.put(moduleId, piece);
            services.get(moduleId).error(owner
                    ? ownerCode : "chain_member_failed", piece);
            if (module != null) {
                disabled.add(new Disable(moduleId, module, owner
                        ? ownerReason : "chain-member-failed"));
            }
        }
        for (Map.Entry<String, List<String>> entry : republish.entrySet()) {
            String shared = entry.getKey();
            if (!republishTarget && targetOf(shared).equals(target)) {
                continue;
            }
            List<String> survivors = entry.getValue();
            byte[] output = survivors.size() == 1
                    ? standaloneOutputs.get(survivors.getFirst()).get(shared)
                    : stagedPrefix(shared, survivors);
            byte[] original = stagedOriginals.get(shared);
            if (output != null && original != null) {
                publish(shared, output, original, survivors);
            }
        }
    }

    /**
     * Output proven in preflight for {@code members} when they are exactly
     * the first members of the staged chain of {@code target}, otherwise
     * {@code null}.
     */
    private byte[] stagedPrefix(String target, List<String> members) {
        List<String> chain = stagedChains.get(target);
        List<byte[]> prefixes = stagedPrefixes.get(target);
        if (chain == null || prefixes == null || members.isEmpty()
                || members.size() > chain.size()
                || prefixes.size() < members.size()
                || !members.equals(chain.subList(0, members.size()))) {
            return null;
        }
        return prefixes.get(members.size() - 1);
    }

    private void disableAll(List<Disable> disabled) {
        for (Disable entry : disabled) {
            try {
                entry.module().setEnabled(false, entry.reason());
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                services.get(entry.moduleId()).error(
                        "runtime_disable_failed",
                        throwable.getClass().getName());
            }
        }
    }

    private synchronized void publish(String target, byte[] output,
            byte[] original, List<String> members) {
        LinkedHashMap<String, byte[]> outputs = mutableBytes(approved);
        LinkedHashMap<String, byte[]> originals =
                mutableBytes(approvedOriginals);
        outputs.put(target, output.clone());
        originals.put(target, original.clone());
        approved = immutableBytes(outputs);
        approvedOriginals = immutableBytes(originals);
        LinkedHashMap<String, List<String>> included =
                new LinkedHashMap<>(approvedMembers);
        included.put(target, List.copyOf(members));
        approvedMembers = Collections.unmodifiableMap(included);
    }

    private synchronized void removeApproved(String target) {
        if (!approved.containsKey(target)) {
            return;
        }
        LinkedHashMap<String, byte[]> outputs = mutableBytes(approved);
        LinkedHashMap<String, byte[]> originals =
                mutableBytes(approvedOriginals);
        outputs.remove(target);
        originals.remove(target);
        approved = immutableBytes(outputs);
        approvedOriginals = immutableBytes(originals);
        LinkedHashMap<String, List<String>> included =
                new LinkedHashMap<>(approvedMembers);
        included.remove(target);
        approvedMembers = Collections.unmodifiableMap(included);
    }

    private synchronized void removePrepared(String moduleId) {
        prepared.remove(moduleId);
        contexts.remove(moduleId);
    }

    private synchronized void discardApproved(String moduleId) {
        LinkedHashMap<String, byte[]> outputs = mutableBytes(approved);
        LinkedHashMap<String, byte[]> originals =
                mutableBytes(approvedOriginals);
        LinkedHashMap<String, List<String>> included =
                new LinkedHashMap<>(approvedMembers);
        for (String target : targetsOf(moduleId)) {
            for (String key : variantsByTarget.getOrDefault(target,
                    List.of(target))) {
                // Only outputs that carry this leaf's transform go; a
                // candidate the leaf never took keeps its published output.
                List<String> members = included.get(key);
                if (members != null && !members.contains(moduleId)) {
                    continue;
                }
                outputs.remove(key);
                originals.remove(key);
                included.remove(key);
            }
        }
        approved = immutableBytes(outputs);
        approvedOriginals = immutableBytes(originals);
        approvedMembers = Collections.unmodifiableMap(included);
        for (Set<String> exposed : luaExposed.values()) {
            exposed.remove(moduleId);
        }
    }

    private void rejectPrematureLoad(String moduleId, String phase) {
        states.put(moduleId, "rejected_target_loaded_during_activation");
        services.get(moduleId).error("target_loaded_during_activation",
                phase);
    }

    private void exposeActiveModule(String moduleId, SMBRuntimeModule module) {
        List<Object> exposers;
        synchronized (this) {
            exposers = new ArrayList<>(luaExposed.keySet());
        }
        for (Object exposer : exposers) {
            exposeOne(exposer, moduleId, module);
        }
    }

    private void exposeOne(Object exposer, String moduleId,
            SMBRuntimeModule module) {
        synchronized (this) {
            Set<String> exposed = luaExposed.computeIfAbsent(
                    exposer, ignored -> new LinkedHashSet<>());
            if (!exposed.add(moduleId)) {
                return;
            }
        }
        try {
            module.exposeLua(exposer);
            services.get(moduleId).event("lua_exposed");
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            synchronized (this) {
                Set<String> exposed = luaExposed.get(exposer);
                if (exposed != null) {
                    exposed.remove(moduleId);
                }
                states.put(moduleId, "failed_lua_exposure");
            }
            services.get(moduleId).error("lua_exposure_failed",
                    throwable.getClass().getName());
        }
    }

    private static Integer chainKey(SMBRuntimeModule module) {
        try {
            if (!module.acceptsTransformedInput()) {
                return null;
            }
            return module.chainOrder();
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            return null;
        }
    }

    private static Comparator<Registration> chainComparator(
            Map<String, Integer> chainKeys) {
        return (left, right) -> {
            String leftId = left.descriptor().moduleId();
            String rightId = right.descriptor().moduleId();
            Integer leftKey = chainKeys.get(leftId);
            Integer rightKey = chainKeys.get(rightId);
            boolean leftChain = leftKey != null;
            boolean rightChain = rightKey != null;
            if (leftChain != rightChain) {
                return leftChain ? 1 : -1;
            }
            if (leftChain) {
                int order = Integer.compare(leftKey, rightKey);
                if (order != 0) {
                    return order;
                }
            }
            return leftId.compareTo(rightId);
        };
    }

    private static void reportError(DiagnosticSink sink, String moduleId,
            String code, String detail) {
        try {
            sink.error(moduleId, code, detail);
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
        }
    }

    private static void requireImplementationContract(
            Registration registration) {
        SMBRuntimeModuleDescriptorV2 descriptor = registration.descriptor();
        if (!descriptor.moduleId().equals(registration.implementationId())) {
            throw new IllegalStateException(
                    "protocol 2 moduleId differs from signed descriptor");
        }
        if (!descriptor.targets().equals(
                registration.implementationTargets())) {
            throw new IllegalStateException(
                    "protocol 2 targets differ from signed descriptor");
        }
    }

    private static Map<String, byte[]> immutableBytes(
            Map<String, byte[]> source) {
        LinkedHashMap<String, byte[]> copy = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : source.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().clone());
        }
        return Collections.unmodifiableMap(copy);
    }

    private static LinkedHashMap<String, byte[]> mutableBytes(
            Map<String, byte[]> source) {
        LinkedHashMap<String, byte[]> copy = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : source.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().clone());
        }
        return copy;
    }

    private Set<String> targetsOf(String moduleId) {
        Registration registration = registrationsById.get(moduleId);
        return registration == null
                ? Set.of() : registration.descriptor().targets();
    }

    private static byte[] applyStep(SMBRuntimeModule module, String target,
            byte[] current) throws Exception {
        byte[] input = current.clone();
        byte[] before = input.clone();
        byte[] output = module.transformClass(target, input);
        if (!Arrays.equals(input, before)) {
            throw new IllegalStateException(
                    "module mutated preflight input: " + target);
        }
        byte[] accepted = output == null ? before : output.clone();
        if (accepted.length == 0 || accepted.length > MAX_CLASS_BYTES) {
            throw new IllegalStateException(
                    "module returned invalid transform size: " + target);
        }
        requireTransformIdentity(target, before, accepted);
        return accepted;
    }

    private static void requireOriginal(String expectedName, byte[] original) {
        ClassIdentity identity = classIdentity(original);
        if (!expectedName.equals(identity.name())) {
            throw new IllegalStateException(
                    "protocol 2 transform changed class identity: "
                            + expectedName);
        }
        requireVerifiedClass(expectedName, "original", original);
    }

    private static void requireTransformIdentity(String expectedName,
            byte[] input, byte[] transformed) {
        ClassIdentity before = classIdentity(input);
        ClassIdentity after = classIdentity(transformed);
        if (!expectedName.equals(before.name())
                || !expectedName.equals(after.name())
                || before.major() != after.major()) {
            throw new IllegalStateException(
                    "protocol 2 transform changed class identity: "
                            + expectedName);
        }
        if (!Arrays.equals(input, transformed)) {
            requireVerifiedClass(expectedName, "transformed", transformed);
        }
    }

    private static void requireVerifiedClass(String expectedName,
            String stage, byte[] bytes) {
        try {
            // The default JDK verifier resolves hierarchy by defining classes.
            // Runtime preflight must inspect dependencies without loading any
            // leaf target before its complete transform set is approved.
            List<VerifyError> errors = CLASS_VERIFIER.verify(bytes);
            if (!errors.isEmpty()) {
                throw new IllegalStateException(
                        "protocol 2 " + stage
                                + " class verification failed: "
                                + expectedName + " errors=" + errors.size());
            }
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (RuntimeException | LinkageError exception) {
            throw new IllegalStateException(
                    "protocol 2 " + stage
                            + " class verification failed: "
                            + expectedName,
                    exception);
        }
    }

    /**
     * Members (methods and the class header) whose symbolic content differs.
     * Constant-pool layout and encoding variants are ignored, so a leaf that
     * rewrites a class without touching a method does not claim it.
     */
    static Set<String> changedMembers(byte[] before, byte[] after) {
        LinkedHashSet<String> changed = new LinkedHashSet<>();
        try {
            Map<String, String> left = memberDigests(before);
            Map<String, String> right = memberDigests(after);
            for (Map.Entry<String, String> entry : right.entrySet()) {
                if (!entry.getValue().equals(left.get(entry.getKey()))) {
                    changed.add(entry.getKey());
                }
            }
            for (String member : left.keySet()) {
                if (!right.containsKey(member)) {
                    changed.add(member);
                }
            }
        } catch (RuntimeException exception) {
            changed.add(CLASS_MEMBER);
        }
        return changed;
    }

    private static Map<String, String> memberDigests(byte[] bytes) {
        ClassModel model = ClassFile.of().parse(bytes);
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        StringBuilder header = new StringBuilder();
        header.append(model.flags().flagsMask()).append('|')
                .append(model.superclass()
                        .map(ClassEntry::asInternalName).orElse("-"));
        for (ClassEntry entry : model.interfaces()) {
            header.append("|I").append(entry.asInternalName());
        }
        for (FieldModel field : model.fields()) {
            header.append("|F").append(field.flags().flagsMask())
                    .append(' ').append(field.fieldName().stringValue())
                    .append(' ').append(field.fieldType().stringValue());
        }
        result.put(CLASS_MEMBER, digestText(header));
        for (MethodModel method : model.methods()) {
            StringBuilder body = new StringBuilder();
            body.append(method.flags().flagsMask());
            method.code().ifPresent(code -> appendCode(code, body));
            result.put(method.methodName().stringValue()
                    + method.methodType().stringValue(), digestText(body));
        }
        return result;
    }

    private static void appendCode(CodeModel code, StringBuilder out) {
        IdentityHashMap<Label, Integer> labels = new IdentityHashMap<>();
        for (CodeElement element : code) {
            if (element instanceof LabelTarget target) {
                out.append(" L").append(label(labels, target.label()));
            } else if (element instanceof ExceptionCatch handler) {
                out.append(" X").append(label(labels, handler.tryStart()))
                        .append(',').append(label(labels, handler.tryEnd()))
                        .append(',').append(label(labels, handler.handler()))
                        .append(',').append(handler.catchType()
                                .map(ClassEntry::asInternalName).orElse("*"));
            } else if (element instanceof Instruction instruction) {
                appendInstruction(instruction, labels, out);
            }
        }
    }

    private static void appendInstruction(Instruction instruction,
            IdentityHashMap<Label, Integer> labels, StringBuilder out) {
        out.append(' ');
        if (instruction instanceof LoadInstruction load) {
            out.append("LOAD ").append(load.typeKind()).append(' ')
                    .append(load.slot());
        } else if (instruction instanceof StoreInstruction store) {
            out.append("STORE ").append(store.typeKind()).append(' ')
                    .append(store.slot());
        } else if (instruction instanceof ConstantInstruction constant) {
            Object value = constant.constantValue();
            out.append("CONST ").append(value == null
                    ? "null" : value.getClass().getSimpleName() + ":" + value);
        } else if (instruction instanceof IncrementInstruction increment) {
            out.append("IINC ").append(increment.slot()).append(',')
                    .append(increment.constant());
        } else if (instruction instanceof BranchInstruction branch) {
            String name = branch.opcode().name();
            out.append(name.endsWith("_W")
                    ? name.substring(0, name.length() - 2) : name)
                    .append(' ').append(label(labels, branch.target()));
        } else if (instruction instanceof LookupSwitchInstruction lookup) {
            out.append("LOOKUPSWITCH d")
                    .append(label(labels, lookup.defaultTarget()));
            for (SwitchCase entry : lookup.cases()) {
                out.append(' ').append(entry.caseValue()).append(':')
                        .append(label(labels, entry.target()));
            }
        } else if (instruction instanceof TableSwitchInstruction table) {
            out.append("TABLESWITCH ").append(table.lowValue()).append('-')
                    .append(table.highValue()).append(" d")
                    .append(label(labels, table.defaultTarget()));
            for (SwitchCase entry : table.cases()) {
                out.append(' ').append(entry.caseValue()).append(':')
                        .append(label(labels, entry.target()));
            }
        } else if (instruction instanceof FieldInstruction field) {
            out.append(field.opcode().name()).append(' ')
                    .append(field.owner().asInternalName()).append('.')
                    .append(field.name().stringValue()).append(':')
                    .append(field.type().stringValue());
        } else if (instruction instanceof InvokeInstruction invoke) {
            out.append(invoke.opcode().name()).append(' ')
                    .append(invoke.owner().asInternalName()).append('.')
                    .append(invoke.name().stringValue())
                    .append(invoke.type().stringValue())
                    .append(invoke.isInterface() ? " I" : "");
        } else if (instruction instanceof InvokeDynamicInstruction dynamic) {
            out.append("INVOKEDYNAMIC ").append(dynamic.name().stringValue())
                    .append(dynamic.type().stringValue()).append(' ')
                    .append(dynamic.bootstrapMethod()).append(' ')
                    .append(dynamic.bootstrapArgs());
        } else if (instruction instanceof NewObjectInstruction object) {
            out.append("NEW ").append(object.className().asInternalName());
        } else if (instruction instanceof NewReferenceArrayInstruction array) {
            out.append("ANEWARRAY ")
                    .append(array.componentType().asInternalName());
        } else if (instruction instanceof NewMultiArrayInstruction array) {
            out.append("MULTIANEWARRAY ")
                    .append(array.arrayType().asInternalName()).append(' ')
                    .append(array.dimensions());
        } else if (instruction instanceof NewPrimitiveArrayInstruction array) {
            out.append("NEWARRAY ").append(array.typeKind());
        } else if (instruction instanceof TypeCheckInstruction check) {
            out.append(check.opcode().name()).append(' ')
                    .append(check.type().asInternalName());
        } else if (instruction
                instanceof DiscontinuedInstruction.JsrInstruction jsr) {
            out.append("JSR ").append(label(labels, jsr.target()));
        } else if (instruction
                instanceof DiscontinuedInstruction.RetInstruction ret) {
            out.append("RET ").append(ret.slot());
        } else {
            out.append(instruction.opcode().name());
        }
    }

    private static int label(IdentityHashMap<Label, Integer> labels,
            Label label) {
        Integer index = labels.get(label);
        if (index == null) {
            index = labels.size();
            labels.put(label, index);
        }
        return index;
    }

    private static String digestText(CharSequence text) {
        MessageDigest digest = ScopedServices.newDigest();
        return ScopedServices.hex(digest.digest(
                text.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static ClassIdentity classIdentity(byte[] bytes) {
        if (bytes == null || bytes.length < 16
                || readU4(bytes, 0) != 0xCAFEBABEL) {
            throw new IllegalStateException("invalid JVM class bytes");
        }
        int major = readU2(bytes, 6);
        int count = readU2(bytes, 8);
        if (count < 2 || count > 65535) {
            throw new IllegalStateException("invalid JVM constant pool");
        }
        String[] utf8 = new String[count];
        int[] classNames = new int[count];
        int offset = 10;
        for (int index = 1; index < count; index++) {
            requireAvailable(bytes, offset, 1);
            int tag = bytes[offset++] & 0xFF;
            switch (tag) {
                case 1 -> {
                    requireAvailable(bytes, offset, 2);
                    int length = readU2(bytes, offset);
                    offset += 2;
                    requireAvailable(bytes, offset, length);
                    utf8[index] = new String(bytes, offset, length,
                            StandardCharsets.UTF_8);
                    offset += length;
                }
                case 3, 4 -> offset = advance(bytes, offset, 4);
                case 5, 6 -> {
                    if (index + 1 >= count) {
                        throw new IllegalStateException(
                                "invalid wide JVM constant");
                    }
                    offset = advance(bytes, offset, 8);
                    index++;
                }
                case 7 -> {
                    requireAvailable(bytes, offset, 2);
                    classNames[index] = readU2(bytes, offset);
                    offset += 2;
                }
                case 8, 16, 19, 20 ->
                        offset = advance(bytes, offset, 2);
                case 9, 10, 11, 12, 17, 18 ->
                        offset = advance(bytes, offset, 4);
                case 15 -> offset = advance(bytes, offset, 3);
                default -> throw new IllegalStateException(
                        "unsupported JVM constant pool tag: " + tag);
            }
        }
        requireAvailable(bytes, offset, 8);
        int thisClass = readU2(bytes, offset + 2);
        if (thisClass <= 0 || thisClass >= count) {
            throw new IllegalStateException("invalid JVM this_class");
        }
        int nameIndex = classNames[thisClass];
        if (nameIndex <= 0 || nameIndex >= count
                || utf8[nameIndex] == null || utf8[nameIndex].isEmpty()) {
            throw new IllegalStateException("invalid JVM class name");
        }
        offset += 6;
        int interfaces = readU2(bytes, offset);
        offset = advance(bytes, offset + 2, interfaces * 2);
        offset = consumeMemberTable(bytes, offset);
        offset = consumeMemberTable(bytes, offset);
        offset = consumeAttributes(bytes, offset);
        if (offset != bytes.length) {
            throw new IllegalStateException(
                    "trailing or malformed JVM class bytes");
        }
        return new ClassIdentity(utf8[nameIndex], major);
    }

    private static int consumeMemberTable(byte[] bytes, int offset) {
        int members = readU2(bytes, offset);
        offset += 2;
        for (int index = 0; index < members; index++) {
            requireAvailable(bytes, offset, 8);
            int attributes = readU2(bytes, offset + 6);
            offset += 8;
            offset = consumeAttributes(bytes, offset, attributes);
        }
        return offset;
    }

    private static int consumeAttributes(byte[] bytes, int offset) {
        int attributes = readU2(bytes, offset);
        return consumeAttributes(bytes, offset + 2, attributes);
    }

    private static int consumeAttributes(byte[] bytes, int offset,
            int attributes) {
        for (int index = 0; index < attributes; index++) {
            requireAvailable(bytes, offset, 6);
            long length = readU4(bytes, offset + 2);
            if (length > Integer.MAX_VALUE) {
                throw new IllegalStateException(
                        "oversized JVM class attribute");
            }
            offset = advance(bytes, offset + 6, (int) length);
        }
        return offset;
    }

    private static int advance(byte[] bytes, int offset, int count) {
        requireAvailable(bytes, offset, count);
        return offset + count;
    }

    private static void requireAvailable(byte[] bytes, int offset, int count) {
        if (offset < 0 || count < 0 || offset > bytes.length - count) {
            throw new IllegalStateException("truncated JVM class bytes");
        }
    }

    private static int readU2(byte[] bytes, int offset) {
        requireAvailable(bytes, offset, 2);
        return ((bytes[offset] & 0xFF) << 8)
                | (bytes[offset + 1] & 0xFF);
    }

    private static long readU4(byte[] bytes, int offset) {
        requireAvailable(bytes, offset, 4);
        return ((long) (bytes[offset] & 0xFF) << 24)
                | ((long) (bytes[offset + 1] & 0xFF) << 16)
                | ((long) (bytes[offset + 2] & 0xFF) << 8)
                | (long) (bytes[offset + 3] & 0xFF);
    }

    private record ClassIdentity(String name, int major) {
    }

    private static Path requirePath(Path path) {
        return require(path, "gameJar").toAbsolutePath().normalize();
    }

    private static <T> T require(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException("null " + name);
        }
        return value;
    }

    /**
     * Exception class and the first 120 characters of its message, for a
     * diagnostic detail (the scoped services still cut details at 160).
     */
    private static String describe(Throwable throwable) {
        String name = throwable.getClass().getSimpleName();
        if (name.isEmpty()) {
            name = throwable.getClass().getName();
        }
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            return name;
        }
        String text = message.strip();
        return name + ": "
                + (text.length() <= 120 ? text : text.substring(0, 120));
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
        if (throwable instanceof Error error
                && "java.lang.ThreadDeath".equals(
                        error.getClass().getName())) {
            throw error;
        }
    }

    private static final class ScopedServices
            implements SMBRuntimeHostServices {
        private final String moduleId;
        private final DiagnosticSink diagnosticSink;
        private final List<String> events = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();

        private ScopedServices(String moduleId,
                DiagnosticSink diagnosticSink) {
            this.moduleId = moduleId;
            this.diagnosticSink = diagnosticSink;
        }

        @Override
        public int apiVersion() {
            return API_VERSION;
        }

        @Override
        public String sha256(Path path) throws IOException {
            if (path == null || !Files.isRegularFile(path)) {
                throw new IOException("hash input is not a regular file");
            }
            MessageDigest digest = newDigest();
            byte[] buffer = new byte[8192];
            try (InputStream input = Files.newInputStream(path)) {
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read != 0) {
                        digest.update(buffer, 0, read);
                    }
                }
            }
            return hex(digest.digest());
        }

        @Override
        public String sha256(byte[] bytes) {
            if (bytes == null) {
                throw new IllegalArgumentException("null hash input");
            }
            return hex(digest(bytes));
        }

        @Override
        public void reportEvent(String event, String... fields) {
            event(event, fields);
        }

        @Override
        public void reportError(String code, String detail) {
            error(code, detail);
        }

        private void event(String event, String... fields) {
            String normalizedEvent = normalize(event);
            LinkedHashMap<String, String> structured = new LinkedHashMap<>();
            int fieldCount = fields == null ? 0 : fields.length;
            int pairs = Math.min(fieldCount / 2, MAX_EVENT_FIELD_PAIRS);
            for (int index = 0; index < pairs; index++) {
                String key = normalize(fields[index * 2]);
                String value = normalize(fields[index * 2 + 1]);
                structured.put(key, value);
            }
            if ((fieldCount & 1) != 0) {
                structured.put("fieldsTruncated", "odd_field_count");
            }
            if (fieldCount / 2 > MAX_EVENT_FIELD_PAIRS) {
                structured.put("fieldsTruncated", "pair_limit");
            }
            StringBuilder value = new StringBuilder(moduleId)
                    .append(':').append(normalizedEvent);
            for (Map.Entry<String, String> entry : structured.entrySet()) {
                value.append(':').append(entry.getKey())
                        .append(':').append(entry.getValue());
            }
            synchronized (events) {
                if (events.size() >= MAX_DIAGNOSTICS) {
                    return;
                }
                events.add(value.toString());
            }
            try {
                diagnosticSink.event(moduleId, normalizedEvent,
                        Collections.unmodifiableMap(structured));
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
            }
        }

        private void error(String code, String detail) {
            String normalizedCode = normalize(code);
            String normalizedDetail = normalize(detail);
            synchronized (errors) {
                if (errors.size() >= MAX_DIAGNOSTICS) {
                    return;
                }
                errors.add(moduleId + ":" + normalizedCode + ":"
                        + normalizedDetail);
            }
            try {
                diagnosticSink.error(moduleId, normalizedCode,
                        normalizedDetail);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
            }
        }

        private List<String> events() {
            synchronized (events) {
                return List.copyOf(events);
            }
        }

        private List<String> errors() {
            synchronized (errors) {
                return List.copyOf(errors);
            }
        }

        private static String normalize(String value) {
            if (value == null || value.isBlank()) {
                return "unspecified";
            }
            String result = value.trim().replace('\t', '_')
                    .replace('\r', '_').replace('\n', '_');
            return result.length() <= 160
                    ? result : result.substring(0, 160);
        }

        private static byte[] digest(byte[] bytes) {
            return newDigest().digest(bytes);
        }

        private static MessageDigest newDigest() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 unavailable", exception);
            }
        }

        private static String hex(byte[] bytes) {
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                result.append(String.format("%02X", value & 0xFF));
            }
            return result.toString();
        }
    }
}
