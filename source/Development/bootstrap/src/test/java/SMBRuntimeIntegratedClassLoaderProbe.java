public final class SMBRuntimeIntegratedClassLoaderProbe {
    private static final String[] DEFAULT_TARGETS = {
        "zombie.iso.fboRenderChunk.FBORenderCell",
        "zombie.iso.fboRenderChunk.FBORenderTrees",
        "zombie.iso.objects.IsoTree"
    };

    private SMBRuntimeIntegratedClassLoaderProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        ClassLoader systemLoader = ClassLoader.getSystemClassLoader();
        ClassLoader probeLoader =
                SMBRuntimeIntegratedClassLoaderProbe.class.getClassLoader();
        if (systemLoader != probeLoader) {
            throw new IllegalStateException(
                    "probe was not defined by the configured system loader");
        }

        String[] requestedTargets = arguments.length == 0
                ? DEFAULT_TARGETS
                : arguments.clone();
        java.util.LinkedHashSet<String> targets =
                new java.util.LinkedHashSet<>();
        for (String requestedTarget : requestedTargets) {
            if (requestedTarget == null || requestedTarget.isBlank()) {
                throw new IllegalArgumentException(
                        "probe target must not be blank");
            }
            String target = requestedTarget.replace('/', '.');
            if (!target.startsWith("zombie.") || !targets.add(target)) {
                throw new IllegalArgumentException(
                        "invalid or duplicate probe target: "
                                + requestedTarget);
            }
        }

        int loaded = 0;
        for (String target : targets) {
            Class<?> type = Class.forName(target, false, systemLoader);
            if (type.getClassLoader() != systemLoader) {
                throw new IllegalStateException(
                        "target escaped the configured system loader: " + target);
            }
            loaded++;
        }

        System.out.println(
                "SMB_RUNTIME_INTEGRATED_CLASSLOADER_PROBE_PASS"
                        + " loader=" + systemLoader.getClass().getName()
                        + " targets=" + loaded);
    }
}
