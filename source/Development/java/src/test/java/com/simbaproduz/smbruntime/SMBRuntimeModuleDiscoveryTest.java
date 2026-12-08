package com.simbaproduz.smbruntime;

import java.nio.file.Path;
import java.util.List;

/**
 * Folder listing past the bootstrap's cut, without a JVM launch. Arguments:
 * a root with fewer than 1024 folders, a root with more whose last folders
 * hold one module folder plus a junction and a symbolic link to module
 * folders outside the root, and a bootstrap-config.json naming the large
 * root. The fallback case hands a class without the bootstrap's members:
 * the module folder past the cut is then reported as left out.
 */
public final class SMBRuntimeModuleDiscoveryTest {
    private SMBRuntimeModuleDiscoveryTest() {
    }

    public static void main(String[] args) throws Exception {
        Path small = Path.of(args[0]);
        Path large = Path.of(args[1]);
        Path config = Path.of(args[2]);
        int checks = 0;

        SMBRuntimeModuleDiscovery.Scan smallScan =
                SMBRuntimeModuleDiscovery.scan(List.of(small));
        require(smallScan.beyond() == 0 && smallScan.candidates().isEmpty(),
                "small root: " + smallScan);
        checks++;

        SMBRuntimeModuleDiscovery.Scan largeScan =
                SMBRuntimeModuleDiscovery.scan(List.of(large));
        require(largeScan.beyond() > 0, "large root has no folder past the cut");
        checks++;
        require(largeScan.candidates().size() == 1
                        && largeScan.candidates().get(0).modId().equals("SMB_Last"),
                "only the real module folder is found: " + largeScan.candidates());
        checks++;
        for (SMBRuntimeModuleDiscovery.Candidate candidate : largeScan.candidates()) {
            require(candidate.modRoot().startsWith(large),
                    "candidate outside the root: " + candidate);
        }
        checks++;

        SMBRuntimeModuleDiscovery.recover(null, String.class, config,
                ClassLoader.getSystemClassLoader());
        require(SMBRuntimeModuleDiscovery.issues().equals(
                        List.of("|SMB_Last|discovery_limit|")),
                "fallback issues: " + SMBRuntimeModuleDiscovery.issues());
        checks++;
        require(SMBRuntimeModulesV2.issueSummary().contains("|SMB_Last|discovery_limit|"),
                "fallback missing from moduleIssues: " + SMBRuntimeModulesV2.issueSummary());
        checks++;
        String summary = SMBRuntimeModuleDiscovery.summary();
        require(summary.contains(";found=1;") && summary.contains(";left=SMB_Last;"),
                "fallback summary: " + summary);
        checks++;
        require(SMBRuntimeReport.getStatusJson().contains("\"moduleDiscovery\":\"limit=1024;"),
                "status without moduleDiscovery: " + SMBRuntimeReport.getStatusJson());
        checks++;
        System.out.println("SMB_RUNTIME_MODULE_DISCOVERY_UNIT_PASS checks=" + checks
                + " beyond=" + largeScan.beyond() + " scanMs="
                + largeScan.nanos() / 1_000_000L);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
