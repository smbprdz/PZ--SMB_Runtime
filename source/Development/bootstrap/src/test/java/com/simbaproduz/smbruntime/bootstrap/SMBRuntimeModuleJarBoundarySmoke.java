package com.simbaproduz.smbruntime.bootstrap;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** Neutral fixture for the signed module JAR classpath boundary. */
public final class SMBRuntimeModuleJarBoundarySmoke {
    private static final String ENTRYPOINT =
            "com.simbaproduz.fixture.ValidModule";

    private SMBRuntimeModuleJarBoundarySmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 10) {
            throw new IllegalArgumentException("expected fixture directory");
        }
        Set<String> valid = SMBRuntimeBootstrap.verifyModuleJarBoundary(
                Path.of(arguments[0]), ENTRYPOINT);
        require(valid.equals(Set.of(
                        "com/simbaproduz/fixture/ValidModule.class")),
                "valid leaf boundary changed");

        expectRejection(arguments[1], "module_jar_foreign_class_forbidden");
        expectRejection(arguments[2],
                "module_jar_protected_class_forbidden");
        expectRejection(arguments[3], "module_jar_foreign_class_forbidden");
        expectRejection(arguments[4], "module_jar_foreign_class_forbidden");
        expectRejection(arguments[5],
                "module_jar_version_overlay_forbidden");
        expectRejection(arguments[6],
                "module_jar_service_provider_forbidden");
        expectRejection(arguments[7],
                "module_jar_module_descriptor_forbidden");
        expectRejection(arguments[8], "module_jar_class_path_forbidden");
        expectRejection(arguments[9],
                "module_jar_executable_payload_forbidden");
        expectEntrypointRejection(arguments[0]);
        duplicateClassesRejectEveryOwner();
        entrypointCodeSourceIsExact(arguments[0], arguments[1]);
        System.out.println("SMB_RUNTIME_MODULE_JAR_BOUNDARY_PASS cases=14");
    }

    private static void expectRejection(String path, String code)
            throws Exception {
        try {
            SMBRuntimeBootstrap.verifyModuleJarBoundary(
                    Path.of(path), ENTRYPOINT);
        } catch (Exception exception) {
            require(code.equals(exception.getMessage()),
                    "unexpected boundary rejection: " + exception.getMessage());
            return;
        }
        throw new AssertionError("unsafe module JAR was accepted: " + path);
    }

    private static void expectEntrypointRejection(String path)
            throws Exception {
        try {
            SMBRuntimeBootstrap.verifyModuleJarBoundary(
                    Path.of(path), "com.simbaproduz.fixture.Missing");
        } catch (Exception exception) {
            require("module_entrypoint_missing".equals(exception.getMessage()),
                    "unexpected entrypoint rejection");
            return;
        }
        throw new AssertionError("missing entrypoint was accepted");
    }

    private static void duplicateClassesRejectEveryOwner() {
        Set<String> shared = Set.of("com/simbaproduz/shared/Helper.class");
        SMBRuntimeBootstrap.ModulePlan first = plan(
                "com.simbaproduz.fixture.first", shared);
        SMBRuntimeBootstrap.ModulePlan second = plan(
                "com.simbaproduz.fixture.second", shared);
        SMBRuntimeBootstrap.ModulePlan safe = plan(
                "com.simbaproduz.fixture.safe",
                Set.of("com/simbaproduz/safe/Helper.class"));
        List<SMBRuntimeBootstrap.ModulePlan> accepted =
                SMBRuntimeBootstrap.isolateDuplicateModuleClasses(
                        List.of(first, second, safe));
        require(accepted.size() == 1
                        && "com.simbaproduz.fixture.safe".equals(
                        accepted.get(0).moduleId),
                "duplicate cross-leaf classes were not isolated");
    }

    private static SMBRuntimeBootstrap.ModulePlan plan(
            String moduleId, Set<String> classes) {
        return new SMBRuntimeBootstrap.ModulePlan(
                Path.of(moduleId + ".jar"), moduleId, "SMB_Fixture",
                "1.0.0", 2L, ENTRYPOINT, "runtime-abi",
                "0".repeat(64), List.of("client"),
                List.of("fixture.boundary"), List.of(), classes);
    }

    private static void entrypointCodeSourceIsExact(
            String validJar, String differentJar) throws Exception {
        Path expected = Path.of(validJar).toAbsolutePath().normalize();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[] {expected.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            String expectedHash = sha256(expected);
            SMBRuntimeBootstrap.ModulePlan exact =
                    new SMBRuntimeBootstrap.ModulePlan(
                            expected, "com.simbaproduz.fixture.exact",
                            "SMB_Fixture", "1.0.0", 2L, ENTRYPOINT,
                            "runtime-abi", expectedHash,
                            List.of("client"), List.of("fixture.boundary"),
                            List.of(), Set.of(
                            "com/simbaproduz/fixture/ValidModule.class"));
            require(SMBRuntimeBootstrap.verifyModuleEntrypointSources(
                            List.of(exact), loader).equals(List.of(exact)),
                    "exact entrypoint CodeSource was rejected");
            SMBRuntimeBootstrap.ModulePlan mismatch =
                    new SMBRuntimeBootstrap.ModulePlan(
                            Path.of(differentJar),
                            "com.simbaproduz.fixture.mismatch",
                            "SMB_Fixture", "1.0.0", 2L, ENTRYPOINT,
                            "runtime-abi", sha256(Path.of(differentJar)),
                            List.of("client"), List.of("fixture.boundary"),
                            List.of(), Set.of(
                            "com/simbaproduz/fixture/ValidModule.class"));
            require(SMBRuntimeBootstrap.verifyModuleEntrypointSources(
                            List.of(mismatch), loader).isEmpty(),
                    "mismatched entrypoint CodeSource was accepted");
        }
    }

    private static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                if (count > 0) {
                    digest.update(buffer, 0, count);
                }
            }
        }
        return HexFormat.of().withUpperCase().formatHex(digest.digest());
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
