package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Neutral contract coverage for descriptor and dispatcher protocol 2. */
public final class SMBRuntimeV2DispatcherContractTest {
    private SMBRuntimeV2DispatcherContractTest() {
    }

    public static void main(String[] args) throws java.lang.instrument.IllegalClassFormatException {
        descriptorRoundTripAndStrictValidation();
        clientSelectionAndAtomicPreflight();
        serverSelectionAndRuntimeAbi();
        invalidLeafDoesNotDisableValidLeaf();
        classIdentityMismatchIsRejected();
        truncatedClassIsRejected();
        semanticallyInvalidClassIsRejected();
        targetConflictFailsBeforePreparation();
        alreadyLoadedTargetRejectsOnlyItsLeaf();
        targetLoadDuringActivationNeverPublishesOutput();
        activationFailureNeverPublishesOutput();
        runtimeInputMismatchDisablesLeaf();
        foreignGameLoaderDisablesLeaf();
        luaExposureIsExactlyOncePerExposer();
        genericActivationControlRoutesToProtocol2();
        structuredDiagnosticsReachHostSink();
        chainComposesAfterLegacyInOrder();
        chainAnchorConflictRejectsOnlyLaterMember();
        chainMethodOverlapIsOnlyAWarning();
        chainFailedStandaloneMemberIsSkipped();
        chainActivationFailureRecomputesWithoutMember();
        chainRecomputeCascadesToDependentMember();
        chainRuntimeMismatchDisablesSharedChains();
        chainAlreadyLoadedTargetRejectsEveryOwner();
        chainCapabilityWithoutImplementationIsRejected();
        chainImplementationWithoutCapabilityStaysLegacy();
        chainWindowMemberLoadsOwnSharedTarget();
        chainWindowOtherLeafLoadsSharedTarget();
        chainWindowMemberFailsActivationAfterLoad();
        chainWindowPrefixPublishedBeforeLastMember();
        windowCrossModuleOwnerIsNotSilentlyActive();
        chainWindowPreloadCoversChainTargets();
        chainMismatchKeepsProvenPrefixSurvivors();
        chainFailureDetailKeepsCauseAndLoadThread();
        candidatesStructuralTakesForeignCopy();
        candidatesPointMissingDropsOnlyThatCopy();
        candidatesSignedFailureStillRejects();
        candidatesUnforeseenBytesNameTheTarget();
        candidatesChainConflictDropsOnlyTheCopy();
        candidatesUnlistedOnlyCopyIsNamed();
        candidatesDroppedOwnerKeepsSharedChains();
        candidatesDroppedOwnerAfterSharedDefinition();
        lateTargetKeepsBodyOnlyOutput();
        lateTargetRefusesShapeChange();
        lateTargetMatchesRebuiltClassFile();
        System.out.println("SMB_RUNTIME_V2_DISPATCHER_CONTRACT_PASS");
    }

    private static final String CHAIN = SMBRuntimeV2Dispatcher.CHAIN_CAPABILITY;

    private static final SMBRuntimeV2Dispatcher.Admission SIGNED =
            SMBRuntimeV2Dispatcher.Admission.SIGNED;
    private static final SMBRuntimeV2Dispatcher.Admission STRUCTURAL =
            SMBRuntimeV2Dispatcher.Admission.STRUCTURAL;
    private static final SMBRuntimeV2Dispatcher.Admission NONE =
            SMBRuntimeV2Dispatcher.Admission.NONE;

    /** A copy of {@code base} with one extra method, as a performance mod hands it over. */
    private static byte[] foreignCopy(byte[] base) {
        return ClassFile.of().transformClass(ClassFile.of().parse(base),
                ClassTransform.endHandler(builder -> builder.withMethod(
                        "copyExtra", MethodTypeDesc.of(ConstantDescs.CD_void),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                        method -> method.withCode(CodeBuilder::return_))));
    }

    private static Map<String, List<SMBRuntimeV2Dispatcher.Admission>> admit(
            String target, SMBRuntimeV2Dispatcher.Admission... admissions) {
        return Map.of(target, List.of(admissions));
    }

    private static void candidatesStructuralTakesForeignCopy() {
        String target = "zombie/fixture/Candidate";
        byte[] base = classBytes(target);
        byte[] copy = foreignCopy(base);
        ChainModule structural = ChainModule.member(
                "com.simbaproduz.fixture.cand-structural", 10, target, "a");
        ChainModule plain = ChainModule.member(
                "com.simbaproduz.fixture.cand-plain", 20, target, "b");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(structural), chainRegistration(plain));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(structural.moduleId(), admit(target, SIGNED, STRUCTURAL),
                        plain.moduleId(), admit(target, SIGNED, NONE)));
        require("rejected_target_source_unlisted".equals(
                        dispatcher.snapshot().states().get(plain.moduleId()))
                        && target.equals(dispatcher.issueTargets().get(plain.moduleId())),
                "an owner without a known copy was not refused in preflight: "
                        + dispatcher.snapshot().states());
        Map<Integer, List<String>> variants = dispatcher.preparedVariantChains(target);
        require(variants.get(0).equals(List.of(structural.moduleId()))
                        && variants.get(1).equals(List.of(structural.moduleId())),
                "candidate chains mismatch: " + variants);
        require(dispatcher.activatePrepared().activeModules().equals(
                        Set.of(structural.moduleId())),
                "the refused owner activated");
        byte[] output = dispatcher.transformClass(target, copy);
        require(methodNames(output).equals(List.of("copyExtra", "a")),
                "copy output is not the structural owner on the copy: "
                        + methodNames(output));
        require(methodNames(dispatcher.transformClass(target, base)).equals(List.of("a")),
                "the game bytes got the refused owner");
        require(plain.calls.isEmpty() || !plain.calls.contains("activate"),
                "the refused owner was activated");
    }

    private static void candidatesPointMissingDropsOnlyThatCopy() {
        String target = "zombie/fixture/PointMissing";
        String other = "zombie/fixture/PointOther";
        byte[] base = classBytes(target);
        byte[] copy = foreignCopy(base);
        ChainModule picky = ChainModule.member(
                "com.simbaproduz.fixture.cand-picky", 10, target, "a");
        picky.rejectsWhen = names -> names.contains("copyExtra");
        ChainModule bystander = ChainModule.member(
                "com.simbaproduz.fixture.cand-bystander", 10, other, "z");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(picky), chainRegistration(bystander));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy),
                        other, List.of(classBytes(other))),
                Map.of(picky.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        require("rejected_target_point_missing".equals(
                        dispatcher.snapshot().states().get(picky.moduleId()))
                        && target.equals(dispatcher.issueTargets().get(picky.moduleId())),
                "a module whose point is missing in a known copy was not refused"
                        + " in preflight: " + dispatcher.snapshot().states());
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.activatePrepared();
        require(result.activeModules().equals(Set.of(bystander.moduleId())),
                "the point refusal reached another module: " + result.states());
        require(dispatcher.transformClass(target, copy) == null
                        && dispatcher.transformClass(target, base) == null,
                "a refused module still transformed its target");

        ChainModule only = ChainModule.member(
                "com.simbaproduz.fixture.cand-only-copy", 10, target, "a");
        only.rejectsWhen = names -> names.contains("copyExtra");
        SMBRuntimeV2Dispatcher copyOnly = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(only));
        copyOnly.preflightCandidates(Map.of(target, List.of(copy)),
                Map.of(only.moduleId(), admit(target, STRUCTURAL)));
        require("rejected_target_point_missing".equals(
                        copyOnly.snapshot().states().get(only.moduleId()))
                        && target.equals(copyOnly.issueTargets().get(only.moduleId())),
                "a module with no usable candidate was not refused by name: "
                        + copyOnly.snapshot().states());
    }

    private static void candidatesSignedFailureStillRejects() {
        String target = "zombie/fixture/SignedFailure";
        byte[] base = classBytes(target);
        byte[] copy = foreignCopy(base);
        ChainModule listed = ChainModule.member(
                "com.simbaproduz.fixture.cand-listed", 10, target, "a");
        listed.rejectsWhen = names -> names.contains("copyExtra");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(listed));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(listed.moduleId(), admit(target, SIGNED, SIGNED)));
        require("rejected_preflight".equals(
                        dispatcher.snapshot().states().get(listed.moduleId())),
                "a failure on signed bytes did not reject the module");
    }

    private static void candidatesUnforeseenBytesNameTheTarget() {
        String target = "zombie/fixture/Unforeseen";
        byte[] base = classBytes(target);
        byte[] copy = foreignCopy(base);
        ChainModule owner = ChainModule.member(
                "com.simbaproduz.fixture.cand-unforeseen", 10, target, "a");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(owner));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(owner.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        dispatcher.activatePrepared();
        byte[] other = base.clone();
        other[other.length - 1] ^= 1;
        require(dispatcher.transformClass(target, other) == null
                        && "rejected_runtime_input_mismatch".equals(
                                dispatcher.snapshot().states().get(owner.moduleId()))
                        && target.equals(dispatcher.issueTargets().get(owner.moduleId())),
                "bytes no candidate foresaw were not refused by name");
    }

    private static void candidatesChainConflictDropsOnlyTheCopy() {
        String target = "zombie/fixture/CopyConflict";
        byte[] base = classBytes(target);
        byte[] copy = foreignCopy(base);
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.cand-conflict-a", 10, target, "a");
        ChainModule later = ChainModule.member(
                "com.simbaproduz.fixture.cand-conflict-b", 20, target, "b");
        later.rejectsWhen = names -> names.contains("a")
                && names.contains("copyExtra");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(first), chainRegistration(later));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(first.moduleId(), admit(target, SIGNED, STRUCTURAL),
                        later.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        Map<Integer, List<String>> variants = dispatcher.preparedVariantChains(target);
        require(variants.get(0).equals(List.of(first.moduleId()))
                        && variants.get(1).equals(List.of(first.moduleId()))
                        && "rejected_target_conflict".equals(
                                dispatcher.snapshot().states().get(later.moduleId())),
                "a module that cannot follow on a known copy was not refused whole: "
                        + variants + " " + dispatcher.snapshot().states());
    }

    private static void candidatesUnlistedOnlyCopyIsNamed() {
        String target = "zombie/fixture/UnlistedCopy";
        FixtureModule module = new FixtureModule(
                "com.simbaproduz.fixture.cand-unlisted", Set.of(target), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration(module, "SMB_FixtureUnlisted",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), module.targetClasses()));
        dispatcher.preflight(Map.of(target, classBytes(target)),
                Map.of(module.moduleId(), Set.of(target)));
        require("rejected_target_source_unlisted".equals(
                        dispatcher.snapshot().states().get(module.moduleId()))
                        && target.equals(dispatcher.issueTargets().get(module.moduleId())),
                "unlisted bytes were not refused by name: "
                        + dispatcher.snapshot().states());
    }

    /**
     * The F3 field case: a leaf that does not take another mod's copy of one
     * piece (BODY on ModelManager) shares other pieces with two leaves that
     * never touch that piece (Tattoo and GORE). The leaf without the copy is
     * refused in preflight; the others keep the shared pieces without it and
     * the notice names the right piece.
     */
    private static void candidatesDroppedOwnerKeepsSharedChains() {
        String piece = "zombie/fixture/DropPiece";
        String shared = "zombie/fixture/DropShared";
        byte[] base = classBytes(piece);
        byte[] copy = foreignCopy(base);
        ChainModule tattoo = ChainModule.member(
                "com.simbaproduz.fixture.drop-tattoo", 10, shared, "a");
        ChainModule body = ChainModule.member(
                "com.simbaproduz.fixture.drop-body", 20, Set.of(piece, shared), "b");
        ChainModule gore = ChainModule.member(
                "com.simbaproduz.fixture.drop-gore", 30, shared, "c");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(tattoo), chainRegistration(body),
                chainRegistration(gore));
        dispatcher.preflightCandidates(Map.of(piece, List.of(base, copy),
                        shared, List.of(classBytes(shared))),
                Map.of(body.moduleId(), admit(piece, SIGNED, NONE)));
        require(dispatcher.activatePrepared().activeModules().equals(
                        Set.of(tattoo.moduleId(), gore.moduleId())),
                "a leaf that never touches the piece fell with the one that"
                        + " does not take it: " + dispatcher.snapshot().states());
        require("rejected_target_source_unlisted".equals(
                        dispatcher.snapshot().states().get(body.moduleId()))
                        && piece.equals(dispatcher.issueTargets().get(body.moduleId()))
                        && !dispatcher.issueTargets().containsKey(tattoo.moduleId())
                        && !dispatcher.issueTargets().containsKey(gore.moduleId()),
                "the notice names the wrong piece: " + dispatcher.issueTargets());
        require(methodNames(dispatcher.transformClass(shared,
                        classBytes(shared))).equals(List.of("a", "c")),
                "the shared piece is not the chain without the refused leaf");
    }

    /**
     * The F3 crash (GORE published with PZ Optimization 52286a9f): a leaf
     * patches two classes that must change together (a member added to one,
     * read by the other) and does not take the copy of a third. Whatever the
     * load order, it never reaches one class without the other: it is refused
     * before any of them is defined.
     */
    private static void candidatesDroppedOwnerAfterSharedDefinition() {
        String track = "zombie/fixture/AllTrack";
        String player = "zombie/fixture/AllPlayer";
        String clip = "zombie/fixture/AllClip";
        byte[] base = classBytes(player);
        byte[] copy = foreignCopy(base);
        ChainModule gore = ChainModule.member(
                "com.simbaproduz.fixture.all-gore", 10, Set.of(track, player, clip), "g");
        ChainModule tattoo = ChainModule.member(
                "com.simbaproduz.fixture.all-tattoo", 20, Set.of(track, clip), "t");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(gore), chainRegistration(tattoo));
        dispatcher.preflightCandidates(Map.of(track, List.of(classBytes(track)),
                        player, List.of(base, copy), clip, List.of(classBytes(clip))),
                Map.of(gore.moduleId(), admit(player, SIGNED, NONE)));
        require("rejected_target_source_unlisted".equals(
                        dispatcher.snapshot().states().get(gore.moduleId()))
                        && player.equals(dispatcher.issueTargets().get(gore.moduleId())),
                "a leaf with a known copy it does not take was not refused in"
                        + " preflight: " + dispatcher.snapshot().states());
        require(dispatcher.activatePrepared().activeModules().equals(
                        Set.of(tattoo.moduleId())),
                "only the other leaf should be active");
        List<String> trackMethods = methodNames(dispatcher.transformClass(track,
                classBytes(track)));
        dispatcher.transformClass(player, copy);
        List<String> clipMethods = methodNames(dispatcher.transformClass(clip,
                classBytes(clip)));
        require(trackMethods.equals(List.of("t")) && clipMethods.equals(List.of("t")),
                "the refused leaf reached one class and not the other: track="
                        + trackMethods + " clip=" + clipMethods);
        require(dispatcher.snapshot().activeModules().equals(Set.of(tattoo.moduleId())),
                "a class definition changed who is active");
    }

    private static byte[] classWithWork(String internalName) {
        return ClassFile.of().build(ClassDesc.ofInternalName(internalName),
                builder -> builder.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_SUPER)
                        .withMethod("work", MethodTypeDesc.of(ConstantDescs.CD_void),
                                ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                                method -> method.withCode(CodeBuilder::return_)));
    }

    private static void lateTargetKeepsBodyOnlyOutput() {
        String target = "zombie/fixture/LateBody";
        byte[] base = classWithWork(target);
        byte[] copy = foreignCopy(base);
        ChainModule body = ChainModule.member(
                "com.simbaproduz.fixture.late-body", 10, target, null);
        body.rewrite = "work";
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(body));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(body.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        require(dispatcher.deferLoadedTargets(Set.of(target)).equals(Set.of(target)),
                "loaded target was not deferred");
        dispatcher.rejectAlreadyLoadedTargets(Set.of());
        dispatcher.activatePrepared();
        require(dispatcher.hasPublishedOutput(target),
                "deferred target has no output after activation");
        byte[] output = dispatcher.transformLoaded(target, copy);
        require(output != null && SMBRuntimeV2Dispatcher.retransformChange(copy, output) == null
                        && dispatcher.snapshot().activeModules().equals(Set.of(body.moduleId())),
                "a body-only output was refused for a loaded target");
    }

    private static void lateTargetRefusesShapeChange() {
        String target = "zombie/fixture/LateShape";
        byte[] base = classWithWork(target);
        byte[] copy = foreignCopy(base);
        ChainModule adds = ChainModule.member(
                "com.simbaproduz.fixture.late-shape", 10, target, "added");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(adds));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(adds.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        dispatcher.deferLoadedTargets(Set.of(target));
        dispatcher.activatePrepared();
        require(dispatcher.transformLoaded(target, copy) == null,
                "an output adding a method was handed to a loaded class");
        require("rejected_target_already_loaded".equals(
                        dispatcher.snapshot().states().get(adds.moduleId()))
                        && target.equals(dispatcher.issueTargets().get(adds.moduleId()))
                        && adds.disableReasons.contains("target-already-loaded"),
                "a loaded target with a new member was not refused by name: "
                        + dispatcher.snapshot().states());
        require("methods".equals(SMBRuntimeV2Dispatcher.retransformChange(base,
                        foreignCopy(base))),
                "a new method was not reported as a shape change");
    }

    /**
     * The JVM hands a retransformation a class file rebuilt from memory when
     * no retransforming agent kept the defined bytes: same content, another
     * constant pool. It must still pick the candidate it came from.
     */
    private static void lateTargetMatchesRebuiltClassFile() {
        String target = "zombie/fixture/LateRebuilt";
        byte[] base = classWithWork(target);
        byte[] copy = foreignCopy(base);
        byte[] rebuilt = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL)
                .transformClass(ClassFile.of().parse(copy), ClassTransform.ACCEPT_ALL);
        require(!Arrays.equals(rebuilt, copy), "fixture rebuild kept the same bytes");
        ChainModule body = ChainModule.member(
                "com.simbaproduz.fixture.late-rebuilt", 10, target, null);
        body.rewrite = "work";
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(body));
        dispatcher.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(body.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        dispatcher.deferLoadedTargets(Set.of(target));
        dispatcher.activatePrepared();
        byte[] output = dispatcher.transformLoaded(target, rebuilt);
        require(output != null && methodNames(output).contains("copyExtra")
                        && dispatcher.snapshot().activeModules().equals(Set.of(body.moduleId())),
                "a rebuilt class file of the copy was not matched: "
                        + dispatcher.snapshot().states());

        ChainModule other = ChainModule.member(
                "com.simbaproduz.fixture.late-rebuilt-other", 10, target, null);
        other.rewrite = "work";
        SMBRuntimeV2Dispatcher strict = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(other));
        strict.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(other.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        strict.deferLoadedTargets(Set.of(target));
        strict.activatePrepared();
        byte[] unknown = ClassFile.of().transformClass(ClassFile.of().parse(copy),
                ClassTransform.endHandler(builder -> builder.withMethod(
                        "notACandidate", MethodTypeDesc.of(ConstantDescs.CD_void),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                        method -> method.withCode(CodeBuilder::return_))));
        require(strict.transformLoaded(target, unknown) == null
                        && "rejected_target_already_loaded".equals(
                                strict.snapshot().states().get(other.moduleId()))
                        && target.equals(strict.issueTargets().get(other.moduleId())),
                "a loaded class that is no candidate was not refused by name: "
                        + strict.snapshot().states());

        ChainModule gameOwner = ChainModule.member(
                "com.simbaproduz.fixture.late-rebuilt-game", 10, target, null);
        gameOwner.rewrite = "work";
        SMBRuntimeV2Dispatcher fromGame = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(gameOwner));
        fromGame.preflightCandidates(Map.of(target, List.of(base, copy)),
                Map.of(gameOwner.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        fromGame.deferLoadedTargets(Set.of(target));
        fromGame.activatePrepared();
        byte[] rebuiltGame = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL)
                .transformClass(ClassFile.of().parse(base), ClassTransform.ACCEPT_ALL);
        byte[] fromGameOutput = fromGame.transformLoaded(target, rebuiltGame);
        require(fromGameOutput != null && !methodNames(fromGameOutput).contains("copyExtra")
                        && fromGame.snapshot().activeModules().equals(Set.of(gameOwner.moduleId())),
                "a rebuilt game class was matched with the copy or refused");

        byte[] sameMembers = withWorkBody(base, true);
        byte[] otherBody = withWorkBody(base, false);
        require(SMBRuntimeV2Dispatcher.retransformChange(sameMembers, otherBody) == null
                        && !SMBRuntimeV2Dispatcher.changedMembers(sameMembers, otherBody).isEmpty(),
                "fixture copies do not differ only by a method body");
        ChainModule bodies = ChainModule.member(
                "com.simbaproduz.fixture.late-rebuilt-bodies", 10, target, null);
        bodies.rewrite = "work";
        SMBRuntimeV2Dispatcher byBody = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(bodies));
        byBody.preflightCandidates(Map.of(target, List.of(base, sameMembers)),
                Map.of(bodies.moduleId(), admit(target, SIGNED, STRUCTURAL)));
        byBody.deferLoadedTargets(Set.of(target));
        byBody.activatePrepared();
        byte[] rebuiltOther = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL)
                .transformClass(ClassFile.of().parse(otherBody), ClassTransform.ACCEPT_ALL);
        require(byBody.transformLoaded(target, rebuiltOther) == null
                        && "rejected_target_already_loaded".equals(
                                byBody.snapshot().states().get(bodies.moduleId())),
                "a class with the same members but another body was matched");
    }

    /** {@code base} with the body of {@code work} replaced; the two variants differ only there. */
    private static byte[] withWorkBody(byte[] base, boolean first) {
        return ClassFile.of().transformClass(ClassFile.of().parse(base),
                ClassTransform.transformingMethods(
                        method -> method.methodName().equalsString("work"),
                        (builder, element) -> {
                            if (element instanceof CodeModel) {
                                builder.withCode(code -> {
                                    code.loadConstant(first ? 1 : 2);
                                    code.pop();
                                    code.return_();
                                });
                            } else {
                                builder.with(element);
                            }
                        }));
    }

    private static void chainComposesAfterLegacyInOrder() {
        String target = "zombie/fixture/Chain";
        ChainModule legacy = ChainModule.legacy("com.simbaproduz.fixture.zlegacy",
                target, "legacy");
        ChainModule late = ChainModule.member("com.simbaproduz.fixture.alate",
                20, target, "second");
        ChainModule early = ChainModule.member("com.simbaproduz.fixture.bearly",
                10, target, "first");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(late),
                chainRegistration(early));
        dispatcher.preflight(Map.of(target, source));
        require(dispatcher.preparedChains().get(target).equals(List.of(
                        legacy.moduleId(), early.moduleId(), late.moduleId())),
                "chain order is not legacy first, then chainOrder: "
                        + dispatcher.preparedChains());
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().equals(Set.of(legacy.moduleId(),
                        early.moduleId(), late.moduleId())),
                "chain members did not all activate: " + result.states());
        byte[] output = dispatcher.transformClass(target, source);
        require(methodNames(output).equals(
                        List.of("legacy", "first", "second")),
                "chain output mismatch: " + methodNames(output));
        require(Arrays.equals(legacy.lastInput, source),
                "legacy owner did not receive the original bytes");
        require(methodNames(late.lastInput).equals(
                        List.of("legacy", "first")),
                "later member did not receive the earlier output");
    }

    private static void chainAnchorConflictRejectsOnlyLaterMember() {
        String target = "zombie/fixture/Anchor";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.anchor-first", 10, target, "a");
        ChainModule middle = ChainModule.member(
                "com.simbaproduz.fixture.anchor-middle", 20, target, "b");
        middle.rejectsWhen = names -> names.contains("a");
        ChainModule last = ChainModule.member(
                "com.simbaproduz.fixture.anchor-last", 30, target, "c");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(first), chainRegistration(middle),
                chainRegistration(last));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_target_conflict".equals(
                        result.states().get(middle.moduleId())),
                "anchor failure was not a target conflict: "
                        + result.states());
        require(result.activeModules().equals(
                        Set.of(first.moduleId(), last.moduleId())),
                "anchor conflict affected the earlier or later member");
        require(dispatcher.errors(middle.moduleId()).stream().anyMatch(
                        error -> error.contains("chain_anchor_conflict")),
                "anchor conflict has no scoped diagnostic");
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("a", "c")),
                "chain was not recomputed without the conflicting member");
        require(!middle.calls.contains("activate"),
                "conflicting member was activated");
    }

    private static void chainMethodOverlapIsOnlyAWarning() {
        String target = "zombie/fixture/Overlap";
        ChainModule adder = ChainModule.member(
                "com.simbaproduz.fixture.overlap-adder", 10, target, "m");
        ChainModule rewriter = ChainModule.member(
                "com.simbaproduz.fixture.overlap-rewriter", 20, target, null);
        rewriter.rewrite = "m";
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(adder), chainRegistration(rewriter));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().equals(
                        Set.of(adder.moduleId(), rewriter.moduleId())),
                "method overlap rejected a member: " + result.states());
        String expected = target + "#m()V#" + adder.moduleId() + ","
                + rewriter.moduleId();
        require(dispatcher.chainOverlaps().equals(List.of(expected)),
                "overlap warning mismatch: " + dispatcher.chainOverlaps());
        require(dispatcher.events(rewriter.moduleId()).stream().anyMatch(
                        event -> event.contains("chain_method_overlap")),
                "overlap warning did not reach the scoped diagnostics");
        require(SMBRuntimeV2Dispatcher.changedMembers(source, source)
                        .isEmpty(),
                "identical bytes reported a changed member");
    }

    private static void chainFailedStandaloneMemberIsSkipped() {
        String target = "zombie/fixture/Standalone";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.standalone-first", 10, target, "a");
        ChainModule broken = ChainModule.member(
                "com.simbaproduz.fixture.standalone-broken", 20, target, "b");
        broken.failTransform = true;
        ChainModule last = ChainModule.member(
                "com.simbaproduz.fixture.standalone-last", 30, target, "c");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(first), chainRegistration(broken),
                chainRegistration(last));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_preflight".equals(
                        result.states().get(broken.moduleId())),
                "member broken on the original bytes was not a preflight"
                        + " rejection: " + result.states());
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("a", "c")),
                "chain kept the broken member");
    }

    private static void chainActivationFailureRecomputesWithoutMember() {
        String target = "zombie/fixture/ActivationChain";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.activation-first", 10, target, "a");
        ChainModule failing = ChainModule.member(
                "com.simbaproduz.fixture.activation-middle", 20, target, "b");
        failing.failActivate = true;
        ChainModule last = ChainModule.member(
                "com.simbaproduz.fixture.activation-last", 30, target, "c");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(first), chainRegistration(failing),
                chainRegistration(last));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_activation".equals(
                        result.states().get(failing.moduleId())),
                "activation failure state mismatch: " + result.states());
        require(result.activeModules().equals(
                        Set.of(first.moduleId(), last.moduleId())),
                "activation failure changed sibling activation");
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("a", "c")),
                "published chain still contains the failed member");
    }

    private static void chainRecomputeCascadesToDependentMember() {
        String target = "zombie/fixture/Cascade";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.cascade-first", 10, target, "a");
        first.failActivate = true;
        ChainModule second = ChainModule.member(
                "com.simbaproduz.fixture.cascade-second", 20, target, "b");
        ChainModule dependent = ChainModule.member(
                "com.simbaproduz.fixture.cascade-dependent", 30, target, "c");
        dependent.rejectsWhen = names -> names.contains("b")
                && !names.contains("a");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(first), chainRegistration(second),
                chainRegistration(dependent));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_chain_member_failed".equals(
                        result.states().get(dependent.moduleId())),
                "dependent member was not failed closed: " + result.states());
        require(!dependent.enabled && dependent.disableReasons.contains(
                        "chain-member-failed"),
                "dependent member behavior was not disabled");
        require(result.activeModules().equals(Set.of(second.moduleId())),
                "cascade left the wrong active set: " + result.activeModules());
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("b")),
                "cascade did not republish the surviving chain");
    }

    private static void chainRuntimeMismatchDisablesSharedChains() {
        String shared = "zombie/fixture/SharedA";
        String linked = "zombie/fixture/SharedB";
        String single = "zombie/fixture/SharedC";
        String alone = "zombie/fixture/Alone";
        ChainModule one = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-one", 10, Set.of(shared), "a");
        ChainModule two = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-two", 20,
                Set.of(shared, linked, single), "b");
        ChainModule three = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-three", 30,
                Set.of(linked), "c");
        ChainModule five = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-five", 35,
                Set.of(linked), "e");
        ChainModule six = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-six", 36,
                Set.of(single), "f");
        ChainModule four = ChainModule.member(
                "com.simbaproduz.fixture.mismatch-four", 40, Set.of(alone), "d");
        Map<String, byte[]> originals = new LinkedHashMap<>();
        originals.put(shared, classBytes(shared));
        originals.put(linked, classBytes(linked));
        originals.put(single, classBytes(single));
        originals.put(alone, classBytes(alone));
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(one), chainRegistration(two),
                chainRegistration(three), chainRegistration(five),
                chainRegistration(six), chainRegistration(four));
        dispatcher.preflight(originals);
        dispatcher.activatePrepared();
        for (ChainModule module : List.of(one, two, three, five, six, four)) {
            require(dispatcher.setEnabled(module.moduleId(), true, "fixture"),
                    "fixture did not enable: " + module.moduleId());
        }
        require(methodNames(dispatcher.transformClass(single,
                        originals.get(single))).equals(List.of("b", "f")),
                "shared single chain was not composed before the mismatch");
        byte[] different = originals.get(shared).clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(shared, different) == null,
                "runtime mismatch returned chain bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require("rejected_runtime_input_mismatch".equals(
                        result.states().get(one.moduleId()))
                        && "rejected_runtime_input_mismatch".equals(
                        result.states().get(two.moduleId())),
                "owners of the mismatched target were not failed closed: "
                        + result.states());
        require("rejected_chain_member_failed".equals(
                        result.states().get(three.moduleId()))
                        && "rejected_chain_member_failed".equals(
                        result.states().get(five.moduleId())),
                "two survivors of a shared chain were recomposed on the load"
                        + " thread: " + result.states());
        require(result.activeModules().equals(
                        Set.of(six.moduleId(), four.moduleId()))
                        && result.approvedTargets().equals(
                        Set.of(single, alone)),
                "runtime mismatch touched the wrong leaves: " + result);
        require(methodNames(dispatcher.transformClass(single,
                        originals.get(single))).equals(List.of("f")),
                "single survivor did not keep its standalone output");
        require(!one.enabled && !two.enabled && !three.enabled && !five.enabled
                        && six.enabled && four.enabled,
                "runtime mismatch did not disable exactly the chain");
    }

    private static void chainAlreadyLoadedTargetRejectsEveryOwner() {
        String shared = "zombie/fixture/LoadedShared";
        String linked = "zombie/fixture/LoadedLinked";
        ChainModule one = ChainModule.member(
                "com.simbaproduz.fixture.loaded-one", 10, Set.of(shared), "a");
        ChainModule two = ChainModule.member(
                "com.simbaproduz.fixture.loaded-two", 20,
                Set.of(shared, linked), "b");
        ChainModule three = ChainModule.member(
                "com.simbaproduz.fixture.loaded-three", 30,
                Set.of(linked), "c");
        Map<String, byte[]> originals = new LinkedHashMap<>();
        originals.put(shared, classBytes(shared));
        originals.put(linked, classBytes(linked));
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(one), chainRegistration(two),
                chainRegistration(three));
        dispatcher.preflight(originals);
        dispatcher.rejectAlreadyLoadedTargets(Set.of(shared));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_target_already_loaded".equals(
                        result.states().get(one.moduleId()))
                        && "rejected_target_already_loaded".equals(
                        result.states().get(two.moduleId())),
                "already loaded target did not reject every owner: "
                        + result.states());
        require(result.activeModules().equals(Set.of(three.moduleId())),
                "unrelated chain member did not survive: " + result.states());
        require(methodNames(dispatcher.transformClass(linked,
                        originals.get(linked))).equals(List.of("c")),
                "surviving chain was not recomputed without the rejected"
                        + " owners");
    }

    private static void chainCapabilityWithoutImplementationIsRejected() {
        String target = "zombie/fixture/Contract";
        ChainModule pretender = ChainModule.member(
                "com.simbaproduz.fixture.contract-pretender", 10, target, "a");
        pretender.accepts = false;
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(pretender));
        dispatcher.preflight(Map.of(target, classBytes(target)));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require("rejected_chain_contract".equals(
                        result.states().get(pretender.moduleId())),
                "chain capability without implementation was accepted: "
                        + result.states());
        require(pretender.calls.isEmpty(),
                "rejected chain contract ran a lifecycle method");
    }

    private static void chainImplementationWithoutCapabilityStaysLegacy() {
        String target = "zombie/fixture/Unsigned";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.unsigned-first", 10, target, "a");
        ChainModule second = ChainModule.member(
                "com.simbaproduz.fixture.unsigned-second", 20, target, "b");
        expectFailure(() -> dispatcher(SMBRuntimeMode.CLIENT,
                legacyRegistration(first), legacyRegistration(second)));
        require(first.calls.isEmpty() && second.calls.isEmpty(),
                "unsigned chain claim started before arbitration");
    }

    /**
     * Activation window: the chain member loads the shared target during its
     * own activation. The class carries the legacy owner, already active, and
     * nothing of the member, which is refused instead of ending active.
     */
    private static void chainWindowMemberLoadsOwnSharedTarget() {
        String target = "zombie/fixture/WindowOwn";
        ChainModule legacy = ChainModule.legacy(
                "com.simbaproduz.fixture.window-own-a", target, "a");
        ChainModule member = ChainModule.member(
                "com.simbaproduz.fixture.window-own-b", 10, target, "b");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(member));
        AtomicReference<byte[]> defined = new AtomicReference<>();
        member.onActivate = () -> defined.set(
                dispatcher.transformClass(target, source));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(defined.get() != null
                        && methodNames(defined.get()).equals(List.of("a")),
                "class defined in the window lost the active owner or carried"
                        + " the activating member");
        require(result.activeModules().equals(Set.of(legacy.moduleId())),
                "window left the wrong active set: " + result.states());
        require("rejected_target_loaded_during_activation".equals(
                        result.states().get(member.moduleId())),
                "member missing from the defined class was not refused: "
                        + result.states());
    }

    /**
     * Activation window: a third leaf, activated between the legacy owner and
     * the chain member, loads the shared target. The target is already
     * published for the active legacy owner, so the third leaf loaded a
     * published class and stays active, as in 0.7.2; the member never
     * activates and is named; the legacy owner keeps its transform.
     */
    private static void chainWindowOtherLeafLoadsSharedTarget() {
        String target = "zombie/fixture/WindowOther";
        String other = "zombie/fixture/WindowOtherOwn";
        ChainModule legacy = ChainModule.legacy(
                "com.simbaproduz.fixture.window-other-a", target, "a");
        ChainModule third = ChainModule.legacy(
                "com.simbaproduz.fixture.window-other-c", other, "c");
        ChainModule member = ChainModule.member(
                "com.simbaproduz.fixture.window-other-b", 10, target, "b");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(third),
                chainRegistration(member));
        AtomicReference<byte[]> defined = new AtomicReference<>();
        third.onActivate = () -> defined.set(
                dispatcher.transformClass(target, source));
        dispatcher.preflight(Map.of(target, source, other, classBytes(other)));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(defined.get() != null
                        && methodNames(defined.get()).equals(List.of("a")),
                "class defined by another leaf lost the active owner");
        require(result.activeModules().equals(Set.of(legacy.moduleId(),
                        third.moduleId())),
                "window left the wrong active set: " + result.states());
        require("rejected_target_loaded_during_activation".equals(
                        result.states().get(member.moduleId())),
                "member missing from the defined class was not refused: "
                        + result.states());
        require(!member.calls.contains("activate"),
                "member missing from the defined class was activated");
        require(dispatcher.events(member.moduleId()).stream().anyMatch(
                        event -> event.contains("target_defined_without_module")
                                && event.contains(target)),
                "missing member has no diagnostic naming the target");
    }

    /**
     * Activation window: the member loads the shared target and then fails
     * its activation. Nothing of the member is in the class and its state
     * names the load, never a silent half-applied chain.
     */
    private static void chainWindowMemberFailsActivationAfterLoad() {
        String target = "zombie/fixture/WindowFail";
        ChainModule legacy = ChainModule.legacy(
                "com.simbaproduz.fixture.window-fail-a", target, "a");
        ChainModule member = ChainModule.member(
                "com.simbaproduz.fixture.window-fail-b", 10, target, "b");
        member.failActivate = true;
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(member));
        AtomicReference<byte[]> defined = new AtomicReference<>();
        member.onActivate = () -> defined.set(
                dispatcher.transformClass(target, source));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(defined.get() != null
                        && methodNames(defined.get()).equals(List.of("a")),
                "failed member reached the class defined in the window");
        require(result.activeModules().equals(Set.of(legacy.moduleId())),
                "window left the wrong active set: " + result.states());
        require("rejected_target_loaded_during_activation".equals(
                        result.states().get(member.moduleId())),
                "failed member after the load was not named: "
                        + result.states());
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("a")),
                "published chain contains the failed member");
    }

    /**
     * The shared target is published for the members already active, before
     * the last member activates, and with the whole chain afterwards.
     */
    private static void chainWindowPrefixPublishedBeforeLastMember() {
        String target = "zombie/fixture/WindowPrefix";
        ChainModule legacy = ChainModule.legacy(
                "com.simbaproduz.fixture.window-prefix-a", target, "a");
        ChainModule member = ChainModule.member(
                "com.simbaproduz.fixture.window-prefix-b", 10, target, "b");
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(member));
        AtomicReference<byte[]> published = new AtomicReference<>();
        member.onActivate = () -> published.set(
                approvedBytes(dispatcher, target));
        dispatcher.preflight(Map.of(target, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(published.get() != null
                        && methodNames(published.get()).equals(List.of("a")),
                "active prefix was not published before the last member");
        require(result.activeModules().equals(Set.of(legacy.moduleId(),
                        member.moduleId())),
                "prefix publication changed activation: " + result.states());
        require(methodNames(dispatcher.transformClass(target, source))
                        .equals(List.of("a", "b")),
                "whole chain was not published after the last member");
    }

    /**
     * Two single-owner leaves: the first one's activation loads the target of
     * the second, still waiting. The owner is refused, never left active
     * without its transform in the defined class.
     */
    private static void windowCrossModuleOwnerIsNotSilentlyActive() {
        String loaderTarget = "zombie/fixture/WindowCrossLoader";
        String ownerTarget = "zombie/fixture/WindowCrossOwner";
        ChainModule loader = ChainModule.legacy(
                "com.simbaproduz.fixture.window-cross-a", loaderTarget, "x");
        ChainModule owner = ChainModule.legacy(
                "com.simbaproduz.fixture.window-cross-b", ownerTarget, "y");
        byte[] source = classBytes(ownerTarget);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(loader), chainRegistration(owner));
        AtomicReference<byte[]> defined = new AtomicReference<>(new byte[0]);
        loader.onActivate = () -> defined.set(
                dispatcher.transformClass(ownerTarget, source));
        dispatcher.preflight(Map.of(loaderTarget, classBytes(loaderTarget),
                ownerTarget, source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(defined.get() == null,
                "owner target got bytes before its owner activated");
        require("rejected_target_loaded_during_activation".equals(
                        result.states().get(loader.moduleId()))
                        && "rejected_target_loaded_during_activation".equals(
                        result.states().get(owner.moduleId())),
                "owner of a target defined without it was not refused: "
                        + result.states());
        require(result.activeModules().isEmpty()
                        && !owner.calls.contains("activate"),
                "owner of a vanilla class ended active");
    }

    /**
     * After activation every chain target is listed by the snapshot that the
     * target preload reads, and each load hands out the whole chain without
     * refusing anyone.
     */
    private static void chainWindowPreloadCoversChainTargets() {
        String shared = "zombie/fixture/WindowPreloadShared";
        String alone = "zombie/fixture/WindowPreloadAlone";
        ChainModule legacy = ChainModule.legacy(
                "com.simbaproduz.fixture.window-preload-a", shared, "a");
        ChainModule member = ChainModule.member(
                "com.simbaproduz.fixture.window-preload-b", 10,
                Set.of(shared, alone), "b");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(legacy), chainRegistration(member));
        Map<String, byte[]> originals = Map.of(shared, classBytes(shared),
                alone, classBytes(alone));
        dispatcher.preflight(originals);
        dispatcher.activatePrepared();
        Set<String> listed = dispatcher.snapshot().approvedTargets();
        require(listed.equals(Set.of(shared, alone)),
                "preload list misses chain targets: " + listed);
        require(methodNames(dispatcher.transformClass(shared,
                        originals.get(shared))).equals(List.of("a", "b"))
                        && methodNames(dispatcher.transformClass(alone,
                        originals.get(alone))).equals(List.of("b")),
                "preload did not hand out the composed chain");
        require(dispatcher.snapshot().activeModules().equals(Set.of(
                        legacy.moduleId(), member.moduleId())),
                "preload refused an owner");
    }

    /**
     * Revisao 3 (A4): a(10), b(20) and c(30) share one target and c also owns
     * another. A different input on c's own target disables c; a and b are
     * exactly the first members of the staged chain, so they stay active and
     * the shared target is published with the prefix proven in preflight,
     * without running any leaf transform on the class-loading thread.
     */
    private static void chainMismatchKeepsProvenPrefixSurvivors() {
        String shared = "zombie/fixture/PrefixShared";
        String own = "zombie/fixture/PrefixOwn";
        ChainModule a = ChainModule.member(
                "com.simbaproduz.fixture.prefix-a", 10, Set.of(shared), "a");
        ChainModule b = ChainModule.member(
                "com.simbaproduz.fixture.prefix-b", 20, Set.of(shared), "b");
        ChainModule c = ChainModule.member(
                "com.simbaproduz.fixture.prefix-c", 30, Set.of(shared, own),
                "c");
        Map<String, byte[]> originals = new LinkedHashMap<>();
        originals.put(shared, classBytes(shared));
        originals.put(own, classBytes(own));
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                chainRegistration(a), chainRegistration(b),
                chainRegistration(c));
        dispatcher.preflight(originals);
        dispatcher.activatePrepared();
        for (ChainModule module : List.of(a, b, c)) {
            require(dispatcher.setEnabled(module.moduleId(), true, "fixture"),
                    "fixture did not enable: " + module.moduleId());
        }
        int transformsBefore = Collections.frequency(a.calls, "transform")
                + Collections.frequency(b.calls, "transform")
                + Collections.frequency(c.calls, "transform");
        byte[] different = originals.get(own).clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(own, different) == null,
                "runtime mismatch returned bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require("rejected_runtime_input_mismatch".equals(
                        result.states().get(c.moduleId())),
                "owner of the mismatched target was not failed closed: "
                        + result.states());
        require(result.activeModules().equals(
                        Set.of(a.moduleId(), b.moduleId()))
                        && result.approvedTargets().equals(Set.of(shared)),
                "prefix survivors were dropped: " + result);
        require(methodNames(dispatcher.transformClass(shared,
                        originals.get(shared))).equals(List.of("a", "b")),
                "prefix survivors did not keep the proven prefix output");
        int transformsAfter = Collections.frequency(a.calls, "transform")
                + Collections.frequency(b.calls, "transform")
                + Collections.frequency(c.calls, "transform");
        require(transformsAfter == transformsBefore,
                "a leaf transform ran on the class-loading thread");
        require(a.enabled && b.enabled && !c.enabled
                        && c.disableReasons.equals(
                        List.of("runtime-input-mismatch")),
                "mismatch did not disable exactly the owner: "
                        + c.disableReasons);
    }

    /**
     * Revisao 3 (A6 and A3): a chain anchor conflict keeps the exception
     * class and message next to the target and the members before it, and
     * is reported off the class-loading thread; a refusal decided inside
     * {@code transformClass} is reported with the class-load marker set, so
     * the host keeps it out of the console.
     */
    private static void chainFailureDetailKeepsCauseAndLoadThread() {
        String target = "zombie/fixture/DetailChain";
        ChainModule first = ChainModule.member(
                "com.simbaproduz.fixture.detail-a", 10, target, "a");
        ChainModule picky = ChainModule.member(
                "com.simbaproduz.fixture.detail-b", 20, target, "b");
        picky.rejectsWhen = names -> names.contains("a");
        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        SMBRuntimeV2Dispatcher.DiagnosticSink sink =
                new SMBRuntimeV2Dispatcher.DiagnosticSink() {
                    @Override
                    public void event(String moduleId, String event,
                            Map<String, String> fields) {
                    }

                    @Override
                    public void error(String moduleId, String code,
                            String detail) {
                        errors.add(moduleId + "|" + code + "|" + detail + "|"
                                + SMBRuntimeV2Dispatcher.onClassLoadThread());
                    }
                };
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE,
                List.of(chainRegistration(first), chainRegistration(picky)),
                sink);
        byte[] source = classBytes(target);
        dispatcher.preflight(Map.of(target, source));
        String expected = picky.moduleId() + "|chain_anchor_conflict|"
                + target + " after " + first.moduleId()
                + ": IllegalStateException: fixture anchor not found"
                + "|false";
        require(errors.contains(expected),
                "anchor conflict lost its cause: " + errors);
        dispatcher.activatePrepared();
        require(!SMBRuntimeV2Dispatcher.onClassLoadThread(),
                "class-load marker leaked out of the lifecycle");
        byte[] different = source.clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(target, different) == null,
                "runtime mismatch returned bytes");
        require(errors.contains(first.moduleId()
                        + "|runtime_input_mismatch|" + target + "|true"),
                "refusal inside a class load was not marked: " + errors);
        require(!SMBRuntimeV2Dispatcher.onClassLoadThread(),
                "class-load marker leaked out of transformClass");
    }

    private static byte[] approvedBytes(SMBRuntimeV2Dispatcher dispatcher,
            String target) {
        try {
            java.lang.reflect.Field field = SMBRuntimeV2Dispatcher.class
                    .getDeclaredField("approved");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, byte[]> approved =
                    (Map<String, byte[]>) field.get(dispatcher);
            return approved.get(target);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static SMBRuntimeV2Dispatcher.Registration chainRegistration(
            ChainModule module) {
        Set<String> capabilities = module.legacyOwner
                ? Set.of("fixture.contract")
                : Set.of("fixture.contract", CHAIN);
        return new SMBRuntimeV2Dispatcher.Registration(
                descriptor(module.moduleId(), "SMB_FixtureChain", "1.0.0",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), capabilities,
                        module.targetClasses()), module);
    }

    private static SMBRuntimeV2Dispatcher.Registration legacyRegistration(
            ChainModule module) {
        return new SMBRuntimeV2Dispatcher.Registration(
                descriptor(module.moduleId(), "SMB_FixtureChain", "1.0.0",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT),
                        Set.of("fixture.contract"), module.targetClasses()),
                module);
    }

    private static List<String> methodNames(byte[] bytes) {
        require(bytes != null, "missing class bytes");
        List<String> names = new ArrayList<>();
        for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
            names.add(method.methodName().stringValue());
        }
        return names;
    }

    private static void descriptorRoundTripAndStrictValidation() {
        SMBRuntimeModuleDescriptorV2 descriptor = descriptor(
                "com.simbaproduz.fixture.alpha", "SMB_FixtureAlpha",
                "1.2.3", SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT, SMBRuntimeMode.SERVER),
                Set.of("fixture.alpha"),
                Set.of("zombie/fixture/Alpha"));
        SMBRuntimeModuleDescriptorV2 decoded =
                SMBRuntimeModuleDescriptorV2.decode(descriptor.encode());
        require(descriptor.equals(decoded), "descriptor round trip mismatch");
        expectFailure(() -> SMBRuntimeModuleDescriptorV2.decode(
                descriptor.encode() + "\textra"));
        expectFailure(() -> SMBRuntimeModuleDescriptorV2.decode(
                descriptor.encode().replace("\t2\t", "\t1\t")));
        expectFailure(() -> descriptor(
                "com.simbaproduz.fixture.empty", "SMB_FixtureEmpty",
                "1.0.0", SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of("fixture.empty"),
                Set.of()));
    }

    private static void clientSelectionAndAtomicPreflight() {
        FixtureModule client = new FixtureModule(
                "com.simbaproduz.fixture.client",
                Set.of("zombie/fixture/Client"), false);
        FixtureModule server = new FixtureModule(
                "com.simbaproduz.fixture.server", Set.of(), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(client, "SMB_FixtureClient",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT),
                        Set.of("zombie/fixture/Client")),
                registration(server, "SMB_FixtureServer",
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.SERVER), Set.of()));
        byte[] source = classBytes("zombie/fixture/Client");
        byte[] preserved = source.clone();
        dispatcher.preflight(Map.of("zombie/fixture/Client", source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(Arrays.equals(source, preserved), "preflight mutated source");
        require(result.activeModules().equals(
                        Set.of("com.simbaproduz.fixture.client")),
                "client selection mismatch");
        require(result.states().get("com.simbaproduz.fixture.server")
                        .equals("not_selected_client"),
                "server fixture was not filtered");
        require(client.calls.equals(List.of("prepare", "transform", "activate")),
                "client lifecycle mismatch: " + client.calls);
        require(server.calls.isEmpty(), "server entrypoint lifecycle executed");
        byte[] output = dispatcher.transformClass(
                "zombie/fixture/Client", source);
        require(output != null && Arrays.equals(output, source),
                "approved output mismatch");
        output[0] = 0;
        require(dispatcher.transformClass(
                        "zombie/fixture/Client", source)[0]
                        == (byte) 0xCA,
                "dispatcher exposed mutable output");
    }

    private static void serverSelectionAndRuntimeAbi() {
        FixtureModule server = new FixtureModule(
                "com.simbaproduz.fixture.server", Set.of(), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.SERVER,
                registration(server, "SMB_FixtureServer",
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.SERVER), Set.of()));
        dispatcher.preflight(Map.of());
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().contains(server.moduleId()),
                "server runtime-abi module did not activate");
        require(result.approvedTargets().isEmpty(),
                "runtime-abi module gained a target");
        require(server.mode == SMBRuntimeMode.SERVER,
                "server mode was not propagated");
    }

    private static void invalidLeafDoesNotDisableValidLeaf() {
        FixtureModule good = new FixtureModule(
                "com.simbaproduz.fixture.good",
                Set.of("zombie/fixture/Good"), false);
        FixtureModule bad = new FixtureModule(
                "com.simbaproduz.fixture.bad",
                Set.of("zombie/fixture/BadA", "zombie/fixture/BadB"), true);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(good, "SMB_FixtureGood",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), good.targetClasses()),
                registration(bad, "SMB_FixtureBad",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), bad.targetClasses()));
        Map<String, byte[]> originals = new LinkedHashMap<>();
        originals.put("zombie/fixture/Good",
                classBytes("zombie/fixture/Good"));
        originals.put("zombie/fixture/BadA",
                classBytes("zombie/fixture/BadA"));
        originals.put("zombie/fixture/BadB",
                classBytes("zombie/fixture/BadB"));
        dispatcher.preflight(originals);
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().equals(Set.of(good.moduleId())),
                "invalid leaf changed valid activation");
        require(result.states().get(bad.moduleId())
                        .equals("rejected_preflight"),
                "invalid leaf was not rejected");
        require(dispatcher.transformClass("zombie/fixture/BadA",
                        originals.get("zombie/fixture/BadA")) == null,
                "partial bad output was committed");
        require(dispatcher.transformClass("zombie/fixture/BadB",
                        originals.get("zombie/fixture/BadB")) == null,
                "second bad output was committed");
        require(!bad.calls.contains("activate"),
                "rejected leaf activated");
        require(!dispatcher.errors(bad.moduleId()).isEmpty(),
                "rejected leaf has no scoped diagnostic");
    }

    private static void targetConflictFailsBeforePreparation() {
        FixtureModule first = new FixtureModule(
                "com.simbaproduz.fixture.first",
                Set.of("zombie/fixture/Shared"), false);
        FixtureModule second = new FixtureModule(
                "com.simbaproduz.fixture.second",
                Set.of("zombie/fixture/Shared"), false);
        expectFailure(() -> dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(first, "SMB_FixtureFirst",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), first.targetClasses()),
                registration(second, "SMB_FixtureSecond",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), second.targetClasses())));
        require(first.calls.isEmpty() && second.calls.isEmpty(),
                "conflicting modules started before arbitration");
    }

    private static void classIdentityMismatchIsRejected() {
        WrongIdentityModule module = new WrongIdentityModule();
        SMBRuntimeModuleDescriptorV2 descriptor = descriptor(
                module.moduleId(), "SMB_FixtureWrongIdentity", "1.0.0",
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT),
                Set.of("fixture.identity"), module.targetClasses());
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE,
                List.of(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor, module)));
        dispatcher.preflight(Map.of("zombie/fixture/Identity",
                classBytes("zombie/fixture/Identity")));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().isEmpty(),
                "identity-changing module activated");
        require(result.states().get(module.moduleId())
                        .equals("rejected_preflight"),
                "identity-changing module was not rejected");
    }

    private static void truncatedClassIsRejected() {
        TruncatedClassModule module = new TruncatedClassModule();
        byte[] source = classBytes("zombie/fixture/Truncated");
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.INSTRUMENTATION,
                List.of(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor(module.moduleId(),
                                "SMB_FixtureTruncated", "1.0.0",
                                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                                Set.of(SMBRuntimeMode.CLIENT),
                                Set.of("fixture.truncated"),
                                module.targetClasses()), module)));
        dispatcher.preflight(Map.of(
                "zombie/fixture/Truncated", source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().isEmpty(),
                "truncated class module activated");
        require(result.states().get(module.moduleId())
                        .equals("rejected_preflight"),
                "truncated class output was not rejected in preflight");
    }

    private static void semanticallyInvalidClassIsRejected() {
        InvalidOpcodeModule module = new InvalidOpcodeModule();
        byte[] source = classBytes("zombie/fixture/InvalidOpcode");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                new SMBRuntimeV2Dispatcher.Registration(
                        descriptor(module.moduleId(),
                                "SMB_FixtureInvalidOpcode", "1.0.0",
                                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                                Set.of(SMBRuntimeMode.CLIENT),
                                Set.of("fixture.invalid-opcode"),
                                module.targetClasses()), module));
        dispatcher.preflight(Map.of(
                "zombie/fixture/InvalidOpcode", source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().isEmpty()
                        && "rejected_preflight".equals(
                        result.states().get(module.moduleId())),
                "semantically invalid class output was accepted");
    }

    private static void luaExposureIsExactlyOncePerExposer() {
        FixtureModule module = new FixtureModule(
                "com.simbaproduz.fixture.lua", Set.of(), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(module, "SMB_FixtureLua",
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.CLIENT), Set.of()));
        dispatcher.preflight(Map.of());
        Object first = new Object();
        Object second = new Object();
        dispatcher.exposeLua(first);
        dispatcher.activatePrepared();
        dispatcher.exposeLua(first);
        dispatcher.exposeLua(second);
        require(module.luaExposures == 2,
                "Lua exposure was not once per Exposer");
    }

    private static void alreadyLoadedTargetRejectsOnlyItsLeaf() {
        FixtureModule loaded = new FixtureModule(
                "com.simbaproduz.fixture.loaded",
                Set.of("zombie/fixture/Loaded"), false);
        FixtureModule safe = new FixtureModule(
                "com.simbaproduz.fixture.safe", Set.of(), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(loaded, "SMB_FixtureLoaded",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), loaded.targetClasses()),
                registration(safe, "SMB_FixtureSafe",
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.CLIENT), Set.of()));
        dispatcher.preflight(Map.of("zombie/fixture/Loaded",
                classBytes("zombie/fixture/Loaded")));
        dispatcher.rejectAlreadyLoadedTargets(
                Set.of("zombie/fixture/Loaded"));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(!result.activeModules().contains(loaded.moduleId()),
                "already loaded target owner activated");
        require(result.activeModules().contains(safe.moduleId()),
                "already loaded target rejected an unrelated leaf");
        require(result.states().get(loaded.moduleId()).equals(
                        "rejected_target_already_loaded"),
                "already loaded target state mismatch");
        require(!loaded.calls.contains("activate"),
                "already loaded target owner ran activation");
    }

    private static void targetLoadDuringActivationNeverPublishesOutput() {
        AtomicReference<SMBRuntimeV2Dispatcher> dispatcherRef =
                new AtomicReference<>();
        byte[] source = classBytes("zombie/fixture/Reentrant");
        ReentrantActivationModule module = new ReentrantActivationModule(
                dispatcherRef, source);
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.INSTRUMENTATION,
                List.of(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor(module.moduleId(), "SMB_FixtureReentrant",
                                "1.0.0",
                                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                                Set.of(SMBRuntimeMode.CLIENT),
                                Set.of("fixture.reentrant"),
                                module.targetClasses()), module)));
        dispatcherRef.set(dispatcher);
        dispatcher.preflight(Map.of(
                "zombie/fixture/Reentrant", source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(module.observedDuringActivation == null,
                "target bytes were visible before activation committed");
        require(result.activeModules().isEmpty(),
                "premature target load owner remained active");
        require(result.states().get(module.moduleId()).equals(
                        "rejected_target_loaded_during_activation"),
                "premature target load state mismatch");
        require(dispatcher.transformClass(
                        "zombie/fixture/Reentrant", source) == null,
                "premature target load output was later published");
    }

    private static void activationFailureNeverPublishesOutput() {
        FailingActivationModule module = new FailingActivationModule();
        byte[] source = classBytes("zombie/fixture/ActivationFailure");
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.INSTRUMENTATION,
                List.of(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor(module.moduleId(),
                                "SMB_FixtureActivationFailure", "1.0.0",
                                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                                Set.of(SMBRuntimeMode.CLIENT),
                                Set.of("fixture.activation"),
                                module.targetClasses()), module)));
        dispatcher.preflight(Map.of(
                "zombie/fixture/ActivationFailure", source));
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        require(result.activeModules().isEmpty(),
                "activation-failing leaf remained active");
        require(dispatcher.transformClass(
                        "zombie/fixture/ActivationFailure", source) == null,
                "activation-failing leaf published output");
    }

    private static void runtimeInputMismatchDisablesLeaf() {
        FixtureModule module = new FixtureModule(
                "com.simbaproduz.fixture.runtime-mismatch",
                Set.of("zombie/fixture/RuntimeMismatch"), false);
        byte[] source = classBytes("zombie/fixture/RuntimeMismatch");
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(module, "SMB_FixtureRuntimeMismatch",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT),
                        module.targetClasses()));
        dispatcher.preflight(Map.of(
                "zombie/fixture/RuntimeMismatch", source));
        dispatcher.activatePrepared();
        require(dispatcher.setEnabled(module.moduleId(), true, "fixture"),
                "runtime mismatch fixture did not enable");
        byte[] different = source.clone();
        different[different.length - 1] ^= 1;
        require(dispatcher.transformClass(
                        "zombie/fixture/RuntimeMismatch", different) == null,
                "runtime mismatch returned transformed bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().isEmpty()
                        && result.approvedTargets().isEmpty(),
                "runtime mismatch left the leaf published");
        require("rejected_runtime_input_mismatch".equals(
                        result.states().get(module.moduleId())),
                "runtime mismatch state was not fail-closed");
        require(!module.isEnabled(),
                "runtime mismatch did not disable product behavior");
    }

    private static void foreignGameLoaderDisablesLeaf() throws java.lang.instrument.IllegalClassFormatException {
        String target = "zombie/fixture/ForeignLoader";
        FixtureModule module = new FixtureModule(
                "com.simbaproduz.fixture.foreign-loader", Set.of(target), false);
        byte[] source = classBytes(target);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(SMBRuntimeMode.CLIENT,
                registration(module, "SMB_FixtureForeignLoader",
                        SMBRuntimeModuleDescriptorV2.TRANSFORM,
                        Set.of(SMBRuntimeMode.CLIENT), module.targetClasses()));
        dispatcher.preflight(Map.of(target, source));
        dispatcher.activatePrepared();
        require(dispatcher.setEnabled(module.moduleId(), true, "fixture"),
                "foreign loader fixture did not enable");
        var canonical = ClassLoader.getSystemClassLoader();
        var foreign = new ClassLoader(canonical) {};
        require(dispatcher.transform(null, canonical, target, null, null, source)
                        != null,
                "canonical loader refused audited bytes");
        require(dispatcher.transform(null, foreign, target, null, null, source)
                        == null,
                "foreign loader received transformed bytes");
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().isEmpty()
                        && result.approvedTargets().isEmpty()
                        && "rejected_foreign_game_loader".equals(
                                result.states().get(module.moduleId()))
                        && !module.isEnabled(),
                "foreign loader left the leaf published: " + result.states());
    }

    private static void genericActivationControlRoutesToProtocol2() {
        FixtureModule module = new FixtureModule(
                "com.simbaproduz.fixture.control", Set.of(), false);
        SMBRuntimeV2Dispatcher dispatcher = dispatcher(
                SMBRuntimeMode.CLIENT,
                registration(module, "SMB_FixtureControl",
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.CLIENT), Set.of()));
        dispatcher.preflight(Map.of());
        dispatcher.activatePrepared();
        require(dispatcher.claimsModule(module.moduleId()),
                "protocol 2 host does not claim its module");
        require(!module.isEnabled(),
                "discovered protocol 2 fixture started enabled");
        require(dispatcher.setEnabled(
                        module.moduleId(), true, "contract-test"),
                "protocol 2 enable routing failed");
        require(dispatcher.enabledSummary().equals(
                        module.moduleId() + "=true"),
                "protocol 2 enabled summary mismatch");
    }

    private static void structuredDiagnosticsReachHostSink() {
        ReportingModule module = new ReportingModule();
        AtomicReference<String> observedModule = new AtomicReference<>();
        AtomicReference<String> observedEvent = new AtomicReference<>();
        AtomicReference<Map<String, String>> observedFields =
                new AtomicReference<>();
        AtomicReference<String> observedError = new AtomicReference<>();
        SMBRuntimeV2Dispatcher.DiagnosticSink sink =
                new SMBRuntimeV2Dispatcher.DiagnosticSink() {
                    @Override
                    public void event(String moduleId, String event,
                            Map<String, String> fields) {
                        if ("fixture_event".equals(event)) {
                            observedModule.set(moduleId);
                            observedEvent.set(event);
                            observedFields.set(Map.copyOf(fields));
                        }
                    }

                    @Override
                    public void error(String moduleId, String code,
                            String detail) {
                        if ("fixture_error".equals(code)) {
                            observedError.set(moduleId + ":" + detail);
                        }
                    }
                };
        SMBRuntimeModuleDescriptorV2 descriptor = descriptor(
                module.moduleId(), "SMB_FixtureReporting", "1.0.0",
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of("fixture.reporting"),
                Set.of());
        SMBRuntimeV2Dispatcher dispatcher = new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION,
                List.of(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor, module, module.moduleId(), Set.of())),
                sink);
        dispatcher.preflight(Map.of());
        dispatcher.activatePrepared();
        require(module.moduleId().equals(observedModule.get())
                        && "fixture_event".equals(observedEvent.get()),
                "scoped event did not reach the host sink");
        require(Map.of("alpha", "one", "beta", "two")
                        .equals(observedFields.get()),
                "structured event fields were lost");
        require((module.moduleId() + ":detail").equals(observedError.get()),
                "scoped error did not reach the host sink");
    }

    private static SMBRuntimeV2Dispatcher dispatcher(SMBRuntimeMode mode,
            SMBRuntimeV2Dispatcher.Registration... registrations) {
        return new SMBRuntimeV2Dispatcher(
                Path.of("fixture-game.jar"), mode,
                SMBRuntimeExecutionRoute.OFFLINE, List.of(registrations));
    }

    private static SMBRuntimeV2Dispatcher.Registration registration(
            FixtureModule module, String modId, String compatibilityMode,
            Set<SMBRuntimeMode> modes, Set<String> targets) {
        return new SMBRuntimeV2Dispatcher.Registration(
                descriptor(module.moduleId(), modId, "1.0.0",
                        compatibilityMode, modes,
                        Set.of("fixture.contract"), targets),
                module);
    }

    private static SMBRuntimeModuleDescriptorV2 descriptor(
            String moduleId, String modId, String version,
            String compatibilityMode, Set<SMBRuntimeMode> modes,
            Set<String> capabilities, Set<String> targets) {
        return new SMBRuntimeModuleDescriptorV2(
                moduleId, modId, version,
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                "com.simbaproduz.fixture.NeutralModule",
                compatibilityMode, modes, capabilities, targets);
    }

    private static void expectFailure(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException expected) {
            return;
        }
        throw new AssertionError("expected fail-closed rejection");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static byte[] classBytes(String internalName) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeInt(0xCAFEBABE);
                output.writeShort(0);
                output.writeShort(61);
                output.writeShort(5);
                output.writeByte(1);
                output.writeUTF(internalName);
                output.writeByte(7);
                output.writeShort(1);
                output.writeByte(1);
                output.writeUTF("java/lang/Object");
                output.writeByte(7);
                output.writeShort(3);
                output.writeShort(0x0021);
                output.writeShort(2);
                output.writeShort(4);
                output.writeShort(0);
                output.writeShort(0);
                output.writeShort(0);
                output.writeShort(0);
            }
            return bytes.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static byte[] invalidOpcodeClassBytes(String internalName) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeInt(0xCAFEBABE);
                output.writeShort(0);
                output.writeShort(61);
                output.writeShort(8);
                output.writeByte(1);
                output.writeUTF(internalName);
                output.writeByte(7);
                output.writeShort(1);
                output.writeByte(1);
                output.writeUTF("java/lang/Object");
                output.writeByte(7);
                output.writeShort(3);
                output.writeByte(1);
                output.writeUTF("broken");
                output.writeByte(1);
                output.writeUTF("()V");
                output.writeByte(1);
                output.writeUTF("Code");
                output.writeShort(0x0021);
                output.writeShort(2);
                output.writeShort(4);
                output.writeShort(0);
                output.writeShort(0);
                output.writeShort(1);
                output.writeShort(0x0009);
                output.writeShort(5);
                output.writeShort(6);
                output.writeShort(1);
                output.writeShort(7);
                output.writeInt(13);
                output.writeShort(0);
                output.writeShort(0);
                output.writeInt(1);
                output.writeByte(0xFF);
                output.writeShort(0);
                output.writeShort(0);
                output.writeShort(0);
            }
            return bytes.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static final class FixtureModule implements SMBRuntimeModule {
        private final String moduleId;
        private final Set<String> targets;
        private final boolean failSecondTarget;
        private final List<String> calls = new ArrayList<>();
        private SMBRuntimeMode mode;
        private int luaExposures;
        private boolean enabled;

        private FixtureModule(String moduleId, Set<String> targets,
                boolean failSecondTarget) {
            this.moduleId = moduleId;
            this.targets = Set.copyOf(targets);
            this.failSecondTarget = failSecondTarget;
        }

        @Override
        public String moduleId() {
            return moduleId;
        }

        @Override
        public Set<String> targetClasses() {
            return targets;
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            mode = context.mode();
            calls.add("prepare");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            calls.add("transform");
            if (failSecondTarget && internalName.endsWith("BadB")) {
                throw new IllegalStateException("fixture failure");
            }
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            calls.add("activate");
        }

        @Override
        public void exposeLua(Object exposer) {
            luaExposures++;
        }

        @Override
        public boolean setEnabled(boolean requested, String source) {
            enabled = requested;
            return enabled;
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }
    }

    private static final class ReentrantActivationModule
            implements SMBRuntimeModule {
        private final AtomicReference<SMBRuntimeV2Dispatcher> dispatcher;
        private final byte[] source;
        private byte[] observedDuringActivation;

        ReentrantActivationModule(
                AtomicReference<SMBRuntimeV2Dispatcher> dispatcher,
                byte[] source) {
            this.dispatcher = dispatcher;
            this.source = source.clone();
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.reentrant";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("zombie/fixture/Reentrant");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            observedDuringActivation = dispatcher.get().transformClass(
                    "zombie/fixture/Reentrant", source);
        }
    }

    private static final class FailingActivationModule
            implements SMBRuntimeModule {
        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.activation-failure";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("zombie/fixture/ActivationFailure");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            throw new IllegalStateException("fixture activation failure");
        }
    }

    private static final class WrongIdentityModule
            implements SMBRuntimeModule {
        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.identity";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("zombie/fixture/Identity");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return classBytes("zombie/fixture/Other");
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            throw new AssertionError("rejected identity module activated");
        }
    }

    private static final class TruncatedClassModule
            implements SMBRuntimeModule {
        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.truncated";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("zombie/fixture/Truncated");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return Arrays.copyOf(original, original.length - 8);
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            throw new AssertionError("truncated class module activated");
        }
    }

    private static final class ReportingModule implements SMBRuntimeModule {
        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.reporting";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            context.hostServices().reportEvent("fixture_event",
                    "alpha", "one", "beta", "two");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            throw new AssertionError("runtime-abi transform was invoked");
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            context.hostServices().reportError("fixture_error", "detail");
        }
    }

    /**
     * Fixture leaf that appends one marker method, optionally rewrites an
     * existing method, and can refuse inputs to model a broken anchor.
     */
    private static final class ChainModule implements SMBRuntimeModule {
        private final String moduleId;
        private final Set<String> targets;
        private final int order;
        private final String marker;
        private final boolean legacyOwner;
        private final List<String> calls = new ArrayList<>();
        private final List<String> disableReasons = new ArrayList<>();
        private boolean accepts = true;
        private boolean failTransform;
        private boolean failActivate;
        private String rewrite;
        private Predicate<List<String>> rejectsWhen = names -> false;
        private byte[] lastInput;
        private boolean enabled;
        private Runnable onActivate = () -> { };

        private ChainModule(String moduleId, int order, Set<String> targets,
                String marker, boolean legacyOwner) {
            this.moduleId = moduleId;
            this.order = order;
            this.targets = Set.copyOf(targets);
            this.marker = marker;
            this.legacyOwner = legacyOwner;
        }

        static ChainModule member(String moduleId, int order, String target,
                String marker) {
            return new ChainModule(moduleId, order, Set.of(target), marker,
                    false);
        }

        static ChainModule member(String moduleId, int order,
                Set<String> targets, String marker) {
            return new ChainModule(moduleId, order, targets, marker, false);
        }

        static ChainModule legacy(String moduleId, String target,
                String marker) {
            return new ChainModule(moduleId, 0, Set.of(target), marker, true);
        }

        @Override
        public String moduleId() {
            return moduleId;
        }

        @Override
        public Set<String> targetClasses() {
            return targets;
        }

        @Override
        public int chainOrder() {
            return order;
        }

        @Override
        public boolean acceptsTransformedInput() {
            return !legacyOwner && accepts;
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            calls.add("prepare");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            calls.add("transform");
            lastInput = original.clone();
            if (failTransform) {
                throw new IllegalStateException("fixture transform failure");
            }
            ClassModel model = ClassFile.of().parse(original);
            List<String> names = new ArrayList<>();
            for (MethodModel method : model.methods()) {
                names.add(method.methodName().stringValue());
            }
            if (rejectsWhen.test(names)) {
                throw new IllegalStateException("fixture anchor not found");
            }
            ClassTransform transform = ClassTransform.ACCEPT_ALL;
            if (rewrite != null) {
                String rewritten = rewrite;
                transform = transform.andThen(ClassTransform.transformingMethods(
                        method -> method.methodName().equalsString(rewritten),
                        (builder, element) -> {
                            if (element instanceof CodeModel) {
                                builder.withCode(code -> {
                                    code.iconst_0();
                                    code.pop();
                                    code.return_();
                                });
                            } else {
                                builder.with(element);
                            }
                        }));
            }
            if (marker != null) {
                String added = marker;
                transform = transform.andThen(ClassTransform.endHandler(
                        builder -> builder.withMethod(added,
                                MethodTypeDesc.of(ConstantDescs.CD_void),
                                ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                                method -> method.withCode(
                                        CodeBuilder::return_))));
            }
            return ClassFile.of().transformClass(model, transform);
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            calls.add("activate");
            onActivate.run();
            if (failActivate) {
                throw new IllegalStateException("fixture activation failure");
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

    private static final class InvalidOpcodeModule
            implements SMBRuntimeModule {
        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.invalid-opcode";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("zombie/fixture/InvalidOpcode");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return invalidOpcodeClassBytes(internalName);
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            throw new AssertionError("invalid opcode module activated");
        }
    }
}
