package com.simbaproduz.smbruntime.bootstrap;

import java.nio.file.Path;
import java.util.List;

/** Neutral smoke for the bootstrap-to-core descriptor boundary. */
public final class SMBRuntimeBootstrapDescriptorV2Smoke {
    private SMBRuntimeBootstrapDescriptorV2Smoke() {
    }

    public static void main(String[] args) {
        SMBRuntimeBootstrap.ModulePlan protocol2 =
                new SMBRuntimeBootstrap.ModulePlan(
                        Path.of("fixture-module.jar"),
                        "com.simbaproduz.fixture.protocol2",
                        "SMB_FixtureProtocol2",
                        "1.2.3",
                        2L,
                        "com.simbaproduz.fixture.Protocol2Module",
                        "transform",
                        "fixture-module-hash",
                        List.of("client", "server"),
                        List.of("fixture.capability"),
                        List.of("zombie/fixture/Target"));
        String expected2 = String.join("\t",
                "v2",
                "com.simbaproduz.fixture.protocol2",
                "SMB_FixtureProtocol2",
                "1.2.3",
                "2",
                "com.simbaproduz.fixture.Protocol2Module",
                "transform",
                "client,server",
                "fixture.capability",
                "zombie/fixture/Target");
        require(expected2.equals(protocol2.encode()),
                "protocol 2 descriptor lost signed fields");

        SMBRuntimeBootstrap.ModulePlan legacy =
                new SMBRuntimeBootstrap.ModulePlan(
                        Path.of("legacy-module.jar"),
                        "com.simbaproduz.fixture.legacy",
                        "SMB_FixtureLegacy",
                        "1.0.0",
                        1L,
                        "com.simbaproduz.fixture.LegacyModule",
                        "transform",
                        "fixture-legacy-hash",
                        List.of("client"),
                        List.of("fixture.legacy"),
                        List.of("zombie/fixture/Legacy"));
        String expected1 = String.join("\t",
                "v1",
                "com.simbaproduz.fixture.legacy",
                "1.0.0",
                "com.simbaproduz.fixture.LegacyModule",
                "zombie/fixture/Legacy");
        require(expected1.equals(legacy.encode()),
                "legacy descriptor compatibility changed");
        System.out.println("SMB_RUNTIME_BOOTSTRAP_DESCRIPTOR_V2_PASS");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
