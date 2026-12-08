package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Closed bootstrap-to-core descriptor for module protocol 2.
 *
 * <p>The bootstrap produces this value only from an already verified and
 * signed manifest. The core still validates the complete encoding before it
 * instantiates an entry point.</p>
 */
record SMBRuntimeModuleDescriptorV2(
        String moduleId,
        String modId,
        String moduleVersion,
        int moduleProtocol,
        String entrypoint,
        String compatibilityMode,
        Set<SMBRuntimeMode> modes,
        Set<String> capabilities,
        Set<String> targets) {

    private static final Pattern MODULE_ID =
            Pattern.compile("[a-z0-9][a-z0-9._-]{2,127}");
    private static final Pattern MOD_ID =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{1,63}");
    private static final Pattern VERSION =
            Pattern.compile("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}");
    private static final Pattern ENTRYPOINT = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    private static final Pattern CAPABILITY =
            Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final int MAX_ENCODING = 16 * 1024;
    private static final int MAX_CAPABILITIES = 64;
    private static final int MAX_TARGETS = 128;
    static final int PROTOCOL = 2;
    static final String TRANSFORM = "transform";
    static final String RUNTIME_ABI = "runtime-abi";
    /**
     * Advertised capability of a leaf that joins per-target chains. The same
     * ID is required from the core manifest, so an older core skips the leaf
     * before the generic host sees it.
     */
    static final String CHAIN_CAPABILITY = "modules.chain.v1";

    SMBRuntimeModuleDescriptorV2 {
        require(MODULE_ID.matcher(moduleId).matches(), "moduleId");
        require(MOD_ID.matcher(modId).matches(), "modId");
        require(VERSION.matcher(moduleVersion).matches(), "moduleVersion");
        require(moduleProtocol == PROTOCOL, "moduleProtocol");
        require(ENTRYPOINT.matcher(entrypoint).matches(), "entrypoint");
        require(TRANSFORM.equals(compatibilityMode)
                        || RUNTIME_ABI.equals(compatibilityMode),
                "compatibilityMode");
        modes = immutableModes(modes);
        capabilities = immutableCapabilities(capabilities);
        targets = immutableTargets(targets);
        if (TRANSFORM.equals(compatibilityMode)) {
            require(!targets.isEmpty(), "transformTargets");
        } else {
            require(targets.isEmpty(), "runtimeAbiTargets");
        }
    }

    static SMBRuntimeModuleDescriptorV2 decode(String encoded) {
        require(encoded != null && encoded.length() <= MAX_ENCODING
                        && encoded.indexOf('\r') < 0
                        && encoded.indexOf('\n') < 0,
                "encoding");
        String[] fields = encoded.split("\\t", -1);
        require(fields.length == 10 && "v2".equals(fields[0]), "fields");
        int protocol;
        try {
            protocol = Integer.parseInt(fields[4]);
        } catch (NumberFormatException exception) {
            throw invalid("moduleProtocol");
        }
        return new SMBRuntimeModuleDescriptorV2(
                fields[1], fields[2], fields[3], protocol, fields[5],
                fields[6], parseModes(fields[7]),
                parseCapabilities(fields[8]), parseTargets(fields[9]));
    }

    String encode() {
        return String.join("\t",
                "v2",
                moduleId,
                modId,
                moduleVersion,
                Integer.toString(moduleProtocol),
                entrypoint,
                compatibilityMode,
                joinModes(modes),
                String.join(",", capabilities),
                String.join(",", targets));
    }

    boolean supports(SMBRuntimeMode mode) {
        return modes.contains(mode);
    }

    boolean chainMember() {
        return capabilities.contains(CHAIN_CAPABILITY);
    }

    private static Set<SMBRuntimeMode> parseModes(String field) {
        LinkedHashSet<SMBRuntimeMode> result = new LinkedHashSet<>();
        for (String value : split(field, "modes")) {
            SMBRuntimeMode mode;
            try {
                mode = SMBRuntimeMode.valueOf(value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw invalid("modes");
            }
            require(result.add(mode), "modes");
        }
        return result;
    }

    private static Set<String> parseCapabilities(String field) {
        return new LinkedHashSet<>(split(field, "capabilities"));
    }

    private static Set<String> parseTargets(String field) {
        if (field.isEmpty()) {
            return Set.of();
        }
        return new LinkedHashSet<>(split(field, "targets"));
    }

    private static Set<SMBRuntimeMode> immutableModes(
            Set<SMBRuntimeMode> raw) {
        require(raw != null && !raw.isEmpty() && raw.size() <= 2, "modes");
        LinkedHashSet<SMBRuntimeMode> result = new LinkedHashSet<>();
        for (SMBRuntimeMode mode : raw) {
            require(mode != null && result.add(mode), "modes");
        }
        return Collections.unmodifiableSet(result);
    }

    private static Set<String> immutableCapabilities(Set<String> raw) {
        require(raw != null && !raw.isEmpty()
                        && raw.size() <= MAX_CAPABILITIES,
                "capabilities");
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String capability : raw) {
            require(capability != null
                            && CAPABILITY.matcher(capability).matches()
                            && result.add(capability),
                    "capabilities");
        }
        return Collections.unmodifiableSet(result);
    }

    private static Set<String> immutableTargets(Set<String> raw) {
        require(raw != null && raw.size() <= MAX_TARGETS, "targets");
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String target : raw) {
            requireTarget(target);
            require(result.add(target), "targets");
        }
        return Collections.unmodifiableSet(result);
    }

    private static String joinModes(Set<SMBRuntimeMode> modes) {
        StringBuilder result = new StringBuilder();
        for (SMBRuntimeMode mode : modes) {
            if (!result.isEmpty()) {
                result.append(',');
            }
            result.append(mode.name().toLowerCase(Locale.ROOT));
        }
        return result.toString();
    }

    private static Set<String> split(String field, String name) {
        require(field != null && !field.isEmpty(), name);
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String value : field.split(",", -1)) {
            require(!value.isEmpty() && result.add(value), name);
        }
        return result;
    }

    private static void requireTarget(String target) {
        require(target != null && target.startsWith("zombie/")
                        && !target.endsWith("/")
                        && target.indexOf('.') < 0
                        && target.indexOf(',') < 0
                        && target.indexOf('\t') < 0,
                "targets");
    }

    private static void require(boolean condition, String field) {
        if (!condition) {
            throw invalid(field);
        }
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException(
                "invalid protocol 2 module descriptor: " + field);
    }
}
