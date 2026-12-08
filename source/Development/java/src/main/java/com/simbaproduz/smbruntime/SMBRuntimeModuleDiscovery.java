package com.simbaproduz.smbruntime;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Signed modules the installed bootstrap could not list.
 *
 * <p>Every bootstrap up to 0.7.0 reads at most 1024 folders of each module
 * search root, in the file system's order, and only then sorts them. On a
 * Steam Workshop folder with more items, the SMB items (high IDs, last on
 * NTFS) are never seen and their modules silently stay out. Before the
 * modules are prepared, the core lists the folders past that cut, enters
 * only the folders that hold {@code 42/media/java/smb-runtime-module} (as a
 * mod folder, or under {@code mods} or {@code Contents/mods}), and hands
 * each one to the bootstrap's own verification: signature, game profile,
 * jar hash, jar boundary and entrypoint source. A verified module is
 * attached through {@link Instrumentation#appendToSystemClassLoaderSearch}
 * and joins this session. Nothing is written, nothing outside the search
 * roots is read, and links or junctions are never entered. A module that
 * could not be verified this way is reported with the reason
 * {@value #REASON}.</p>
 */
final class SMBRuntimeModuleDiscovery {
    static final int BOOTSTRAP_LISTING_LIMIT = 1024;
    static final String REASON = "discovery_limit";
    private static final int MAX_MODS_PER_FOLDER = 256;
    static final int SCAN_THREADS = 4;
    private static final int MAX_CONFIG_BYTES = 32 * 1024;
    private static final String BOOTSTRAP_CLASS =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrap";
    private static final String APPLICATION_LOADER_CLASS =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader";
    private static final String CONFIG_NAME = "bootstrap-config.json";
    private static final Path MODULE_PATH =
            Path.of("42", "media", "java", "smb-runtime-module");
    private static final List<JarFile> ATTACHED =
            Collections.synchronizedList(new ArrayList<>());
    private static volatile String summary = "";
    private static volatile List<String> issues = List.of();

    private SMBRuntimeModuleDiscovery() {
    }

    /** One module folder past the bootstrap's listing cut. */
    record Candidate(Path modRoot, String modId) {
        Path moduleDirectory() {
            return modRoot.resolve(MODULE_PATH);
        }
    }

    /** Folders past the cut and the module folders found under them. */
    record Scan(int roots, int beyond, List<Candidate> candidates,
            long nanos) {
    }

    private record Entry(Path path, boolean enterable) {
    }

    /** Status field: what the scan found and what joined the session. */
    static String summary() {
        return summary;
    }

    /** {@code moduleId|modId|reason|target} entries for module folders left out. */
    static List<String> issues() {
        return issues;
    }

    static void recover(Instrumentation instrumentation) {
        Class<?> bootstrap = locateBootstrap();
        if (bootstrap == null) {
            summary = "bootstrap=absent";
            return;
        }
        Path config;
        try {
            config = bootstrapConfig(bootstrap);
        } catch (Throwable throwable) {
            summary = "config=unavailable";
            SMBRuntimeReport.event("module_discovery_unavailable",
                    "detail", "config_location:"
                            + throwable.getClass().getSimpleName());
            return;
        }
        recover(instrumentation, bootstrap, config,
                ClassLoader.getSystemClassLoader());
    }

    static void recover(Instrumentation instrumentation, Class<?> bootstrap,
            Path configPath, ClassLoader loader) {
        Config config;
        try {
            config = readConfig(configPath);
        } catch (Throwable throwable) {
            summary = "config=unreadable";
            SMBRuntimeReport.event("module_discovery_unavailable",
                    "detail", "config:" + throwable.getClass().getSimpleName());
            return;
        }
        Scan scan = scan(config.roots());
        long scanMillis = scan.nanos() / 1_000_000L;
        SMBRuntimeReport.event("module_discovery_scan",
                "limit", Integer.toString(BOOTSTRAP_LISTING_LIMIT),
                "roots", Integer.toString(scan.roots()),
                "beyondLimit", Integer.toString(scan.beyond()),
                "found", Integer.toString(scan.candidates().size()),
                "ms", Long.toString(scanMillis));
        if (scan.candidates().isEmpty()) {
            summary = summaryText(scan, List.of(), List.of(), List.of(), 0);
            return;
        }
        long verifyStart = System.nanoTime();
        List<String> recovered = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<String> left = new ArrayList<>();
        try {
            BootstrapAccess access = BootstrapAccess.open(bootstrap);
            List<Object> plans = access.discover(config.coreRoot(),
                    scan.candidates());
            Map<Path, Object> byDirectory = new LinkedHashMap<>();
            for (Object plan : plans) {
                byDirectory.put(access.moduleJar(plan).getParent()
                        .toAbsolutePath().normalize(), plan);
            }
            Set<String> configured = SMBRuntimeModulesV2.configuredModuleIds();
            Set<String> deliveredClasses = deliveredClassEntries(loader);
            List<Object> accepted = new ArrayList<>();
            Map<Object, Candidate> origin = new LinkedHashMap<>();
            for (Candidate candidate : scan.candidates()) {
                Object plan = byDirectory.get(candidate.moduleDirectory()
                        .toAbsolutePath().normalize());
                if (plan == null) {
                    skipped.add(candidate.modId() + ":not_selected");
                    SMBRuntimeReport.event("module_discovery_skipped",
                            "modId", candidate.modId(),
                            "folder", candidate.modRoot().toString(),
                            "reason", "not_selected");
                    continue;
                }
                String moduleId = access.moduleId(plan);
                if (configured.contains(moduleId)) {
                    skipped.add(candidate.modId() + ":duplicate_module");
                    SMBRuntimeReport.event("module_discovery_skipped",
                            "module", moduleId, "modId", candidate.modId(),
                            "folder", candidate.modRoot().toString(),
                            "reason", "duplicate_module");
                    continue;
                }
                if (!Collections.disjoint(access.classEntries(plan),
                        deliveredClasses)) {
                    skipped.add(candidate.modId() + ":duplicate_class");
                    SMBRuntimeReport.event("module_discovery_skipped",
                            "module", moduleId, "modId", candidate.modId(),
                            "folder", candidate.modRoot().toString(),
                            "reason", "duplicate_class_conflict");
                    continue;
                }
                accepted.add(plan);
                origin.put(plan, candidate);
            }
            List<Object> attached = new ArrayList<>();
            for (Object plan : accepted) {
                JarFile jar = null;
                try {
                    jar = new JarFile(access.moduleJar(plan).toFile(), true);
                    instrumentation.appendToSystemClassLoaderSearch(jar);
                    ATTACHED.add(jar);
                    attached.add(plan);
                } catch (Throwable throwable) {
                    if (jar != null) {
                        jar.close();
                    }
                    Candidate candidate = origin.get(plan);
                    skipped.add(candidate.modId() + ":attach_failed");
                    SMBRuntimeReport.event("module_discovery_skipped",
                            "module", access.moduleId(plan),
                            "modId", candidate.modId(),
                            "reason", "attach_failed",
                            "detail", throwable.getClass().getSimpleName());
                }
            }
            List<Object> sourced = access.verifyEntrypoints(attached, loader);
            List<String> encoded = new ArrayList<>();
            for (Object plan : sourced) {
                String descriptor = access.encode(plan);
                if (descriptor.startsWith("v2\t")) {
                    encoded.add(descriptor);
                }
            }
            Set<String> added = Set.copyOf(
                    SMBRuntimeModulesV2.addRecovered(encoded));
            for (Object plan : attached) {
                Candidate candidate = origin.get(plan);
                String moduleId = access.moduleId(plan);
                if (added.contains(moduleId)) {
                    recovered.add(candidate.modId());
                    SMBRuntimeReport.event("module_discovery_recovered",
                            "module", moduleId, "modId", candidate.modId(),
                            "folder", candidate.modRoot().toString());
                } else {
                    skipped.add(candidate.modId() + ":not_registered");
                    SMBRuntimeReport.event("module_discovery_skipped",
                            "module", moduleId, "modId", candidate.modId(),
                            "reason", "not_registered");
                }
            }
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            String detail = describe(throwable);
            for (Candidate candidate : scan.candidates()) {
                if (!recovered.contains(candidate.modId())) {
                    left.add(candidate.modId());
                }
            }
            SMBRuntimeReport.event("module_discovery_unavailable",
                    "detail", detail,
                    "left", String.join(",", left));
        }
        List<String> entries = new ArrayList<>();
        for (String modId : new TreeSet<>(left)) {
            entries.add("|" + modId + "|" + REASON + "|");
        }
        issues = List.copyOf(entries);
        summary = summaryText(scan, recovered, skipped, left,
                (System.nanoTime() - verifyStart) / 1_000_000L);
    }

    /**
     * Lists every search root and keeps the module folders past the
     * bootstrap's cut. Counting follows the bootstrap: a directory that is
     * not a symbolic link counts, in the order the file system returns it.
     * The folders past the cut are examined by {@value #SCAN_THREADS}
     * threads; the result keeps the listing order.
     */
    static Scan scan(List<Path> roots) {
        long start = System.nanoTime();
        int listed = 0;
        int beyond = 0;
        LinkedHashMap<Path, Candidate> found = new LinkedHashMap<>();
        for (Path root : roots) {
            List<Entry> children;
            Path base;
            try {
                if (!safeDirectory(root)) {
                    continue;
                }
                base = root.toAbsolutePath().normalize();
                children = listDirectories(base, Integer.MAX_VALUE);
            } catch (Exception exception) {
                SMBRuntimeReport.event("module_discovery_root_skipped",
                        "root", root.toString(),
                        "detail", exception.getClass().getSimpleName());
                continue;
            }
            listed++;
            if (children.size() <= BOOTSTRAP_LISTING_LIMIT) {
                continue;
            }
            List<Entry> past = children.subList(BOOTSTRAP_LISTING_LIMIT,
                    children.size());
            beyond += past.size();
            for (Candidate candidate : collectAll(base, past)) {
                found.putIfAbsent(candidate.modRoot(), candidate);
            }
        }
        return new Scan(listed, beyond, List.copyOf(found.values()),
                System.nanoTime() - start);
    }

    private static List<Candidate> collectAll(Path root, List<Entry> past) {
        List<Entry> enterable = new ArrayList<>();
        for (Entry child : past) {
            if (child.enterable()) {
                enterable.add(child);
            }
        }
        if (enterable.isEmpty()) {
            return List.of();
        }
        int parts = Math.min(SCAN_THREADS, enterable.size());
        int size = (enterable.size() + parts - 1) / parts;
        List<List<Candidate>> results = new ArrayList<>();
        List<Thread> workers = new ArrayList<>();
        for (int index = 0; index < enterable.size(); index += size) {
            List<Entry> slice = enterable.subList(index,
                    Math.min(enterable.size(), index + size));
            List<Candidate> result = new ArrayList<>();
            results.add(result);
            Thread worker = new Thread(() -> {
                for (Entry child : slice) {
                    try {
                        collect(root, child.path(), result);
                    } catch (Exception exception) {
                        SMBRuntimeReport.event(
                                "module_discovery_folder_skipped",
                                "folder", child.path().toString(),
                                "detail", exception.getClass().getSimpleName());
                    }
                }
            }, "SMB Runtime module discovery");
            worker.setDaemon(true);
            workers.add(worker);
            worker.start();
        }
        for (Thread worker : workers) {
            try {
                worker.join();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return List.of();
            }
        }
        List<Candidate> merged = new ArrayList<>();
        for (List<Candidate> result : results) {
            merged.addAll(result);
        }
        return merged;
    }

    private static void collect(Path root, Path child, List<Candidate> found)
            throws Exception {
        addModRoot(root, child, found);
        for (Path container : List.of(child.resolve("mods"),
                child.resolve("Contents").resolve("mods"))) {
            try {
                if (!safeChain(child, child.relativize(container))) {
                    continue;
                }
            } catch (NoSuchFileException absent) {
                continue;
            }
            for (Entry mod : listDirectories(container, MAX_MODS_PER_FOLDER)) {
                if (mod.enterable()) {
                    addModRoot(root, mod.path(), found);
                }
            }
        }
    }

    private static void addModRoot(Path root, Path modRoot,
            List<Candidate> found) throws Exception {
        if (!modRoot.startsWith(root)
                || !Files.isDirectory(modRoot.resolve(MODULE_PATH),
                        LinkOption.NOFOLLOW_LINKS)
                || !safeChain(modRoot, MODULE_PATH)) {
            return;
        }
        found.add(new Candidate(modRoot, modRoot.getFileName().toString()));
    }

    /**
     * Directories of one folder in the file system's order, with the
     * attributes the listing already carries (no extra call per entry).
     */
    private static List<Entry> listDirectories(Path directory, int limit)
            throws Exception {
        ArrayList<Entry> result = new ArrayList<>();
        Path base = directory.toAbsolutePath().normalize();
        Files.walkFileTree(base, EnumSet.noneOf(FileVisitOption.class), 1,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path child,
                            BasicFileAttributes attributes) {
                        if (result.size() >= limit) {
                            return FileVisitResult.TERMINATE;
                        }
                        if (attributes.isDirectory()
                                && !attributes.isSymbolicLink()) {
                            Path normalized = child.toAbsolutePath().normalize();
                            boolean inside = base.equals(normalized.getParent());
                            result.add(new Entry(normalized,
                                    inside && !attributes.isOther()));
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path child,
                            java.io.IOException exception) {
                        return FileVisitResult.CONTINUE;
                    }
                });
        return result;
    }

    private static boolean safeDirectory(Path path) throws Exception {
        BasicFileAttributes attributes = Files.readAttributes(path,
                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return attributes.isDirectory() && !attributes.isSymbolicLink()
                && !attributes.isOther();
    }

    private static boolean safeChain(Path base, Path relative)
            throws Exception {
        Path current = base;
        for (Path part : relative) {
            current = current.resolve(part);
            if (!safeDirectory(current)) {
                return false;
            }
        }
        return true;
    }

    private record Config(Path coreRoot, List<Path> roots) {
    }

    private static Config readConfig(Path configPath) throws Exception {
        long size = Files.size(configPath);
        if (size < 1 || size > MAX_CONFIG_BYTES) {
            throw new IllegalStateException("config_size");
        }
        Object parsed = SMBRuntimeJson.parse(new String(
                Files.readAllBytes(configPath), StandardCharsets.UTF_8));
        if (!(parsed instanceof Map<?, ?> object)
                || !(object.get("coreRoot") instanceof String coreRoot)
                || !(object.get("moduleSearchRoots") instanceof List<?> raw)) {
            throw new IllegalStateException("config_fields");
        }
        LinkedHashSet<Path> roots = new LinkedHashSet<>();
        for (Object value : raw) {
            if (value instanceof String text) {
                Path root = Path.of(text);
                if (root.isAbsolute()) {
                    roots.add(root.normalize());
                }
            }
        }
        Path core = Path.of(coreRoot);
        if (!core.isAbsolute()) {
            throw new IllegalStateException("config_core_root");
        }
        return new Config(core.normalize(), List.copyOf(roots));
    }

    private static Class<?> locateBootstrap() {
        ClassLoader system = ClassLoader.getSystemClassLoader();
        List<ClassLoader> loaders = new ArrayList<>();
        if (system != null && APPLICATION_LOADER_CLASS.equals(
                system.getClass().getName())) {
            // The client route's loader also lists the bootstrap jar; the
            // copy that ran is the one defined with that loader's class.
            loaders.add(system.getClass().getClassLoader());
        }
        loaders.add(system);
        for (ClassLoader loader : loaders) {
            if (loader == null) {
                continue;
            }
            try {
                return Class.forName(BOOTSTRAP_CLASS, false, loader);
            } catch (ClassNotFoundException | LinkageError ignored) {
                // Next loader.
            }
        }
        return null;
    }

    private static Path bootstrapConfig(Class<?> bootstrap) throws Exception {
        CodeSource source = bootstrap.getProtectionDomain().getCodeSource();
        URI location = source.getLocation().toURI();
        Path jar = Path.of(location).toAbsolutePath().normalize();
        return jar.getParent().resolve(CONFIG_NAME).normalize();
    }

    private static Set<String> deliveredClassEntries(ClassLoader loader) {
        Set<String> result = new LinkedHashSet<>();
        for (String entrypoint : SMBRuntimeModulesV2.configuredEntrypoints()) {
            try {
                Class<?> type = Class.forName(entrypoint, false, loader);
                CodeSource source = type.getProtectionDomain().getCodeSource();
                Path jarPath = Path.of(source.getLocation().toURI());
                try (JarFile jar = new JarFile(jarPath.toFile(), false)) {
                    for (JarEntry entry : Collections.list(jar.entries())) {
                        if (!entry.isDirectory()
                                && entry.getName().endsWith(".class")) {
                            result.add(entry.getName());
                        }
                    }
                }
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                SMBRuntimeReport.event("module_discovery_delivered_unread",
                        "entrypoint", entrypoint,
                        "detail", throwable.getClass().getSimpleName());
            }
        }
        return result;
    }

    private static String summaryText(Scan scan, List<String> recovered,
            List<String> skipped, List<String> left, long verifyMillis) {
        return "limit=" + BOOTSTRAP_LISTING_LIMIT
                + ";roots=" + scan.roots()
                + ";beyond=" + scan.beyond()
                + ";found=" + scan.candidates().size()
                + ";recovered=" + String.join(",", new TreeSet<>(recovered))
                + ";skipped=" + String.join(",", new TreeSet<>(skipped))
                + ";left=" + String.join(",", new TreeSet<>(left))
                + ";scanMs=" + scan.nanos() / 1_000_000L
                + ";verifyMs=" + verifyMillis;
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
    }

    private static String describe(Throwable throwable) {
        Throwable cause = throwable;
        if (cause instanceof InvocationTargetException invocation
                && invocation.getCause() != null) {
            cause = invocation.getCause();
        }
        return cause.getClass().getSimpleName();
    }

    /** Reflective access to the installed bootstrap's own module verification. */
    private static final class BootstrapAccess {
        private final Method locateCoreManifest;
        private final Method readCoreManifest;
        private final Method selectGame;
        private final Method discoverModules;
        private final Method verifyEntrypoints;
        private final Method encode;
        private final Field moduleJar;
        private final Field moduleId;
        private final Field classEntries;

        private BootstrapAccess(Class<?> bootstrap, Class<?> plan)
                throws Exception {
            locateCoreManifest = method(bootstrap, "locateCoreManifest", 1);
            readCoreManifest = method(bootstrap, "readCoreManifest", 1);
            selectGame = method(bootstrap, "selectGame", 1);
            discoverModules = method(bootstrap, "discoverModules", 3);
            verifyEntrypoints = method(bootstrap,
                    "verifyModuleEntrypointSources", 2);
            encode = plan.getDeclaredMethod("encode");
            encode.setAccessible(true);
            moduleJar = field(plan, "moduleJar");
            moduleId = field(plan, "moduleId");
            classEntries = field(plan, "classEntries");
        }

        static BootstrapAccess open(Class<?> bootstrap) throws Exception {
            Class<?> plan = Class.forName(bootstrap.getName() + "$ModulePlan",
                    false, bootstrap.getClassLoader());
            return new BootstrapAccess(bootstrap, plan);
        }

        List<Object> discover(Path coreRoot, Collection<Candidate> candidates)
                throws Exception {
            Object files = locateCoreManifest.invoke(null, coreRoot);
            Object manifest = readCoreManifest.invoke(null, files);
            Object game = selectGame.invoke(null, manifest);
            List<Path> roots = new ArrayList<>();
            for (Candidate candidate : candidates) {
                roots.add(candidate.modRoot());
            }
            Object result = discoverModules.invoke(null, List.copyOf(roots),
                    manifest, game);
            return objects(result);
        }

        List<Object> verifyEntrypoints(List<Object> plans, ClassLoader loader)
                throws Exception {
            if (plans.isEmpty()) {
                return List.of();
            }
            return objects(verifyEntrypoints.invoke(null, List.copyOf(plans),
                    loader));
        }

        Path moduleJar(Object plan) throws Exception {
            return (Path) moduleJar.get(plan);
        }

        String moduleId(Object plan) throws Exception {
            return (String) moduleId.get(plan);
        }

        @SuppressWarnings("unchecked")
        Set<String> classEntries(Object plan) throws Exception {
            return Set.copyOf((Set<String>) classEntries.get(plan));
        }

        String encode(Object plan) throws Exception {
            return (String) encode.invoke(plan);
        }

        private static List<Object> objects(Object value) {
            if (!(value instanceof List<?> list)) {
                throw new IllegalStateException("bootstrap_result_invalid");
            }
            return new ArrayList<>(list);
        }

        private static Method method(Class<?> type, String name, int arity)
                throws NoSuchMethodException {
            Method found = null;
            for (Method candidate : type.getDeclaredMethods()) {
                if (candidate.getName().equals(name)
                        && candidate.getParameterCount() == arity) {
                    if (found != null) {
                        throw new NoSuchMethodException(name + " ambiguous");
                    }
                    found = candidate;
                }
            }
            if (found == null) {
                throw new NoSuchMethodException(name);
            }
            found.setAccessible(true);
            return found;
        }

        private static Field field(Class<?> type, String name)
                throws NoSuchFieldException {
            Field found = type.getDeclaredField(name);
            found.setAccessible(true);
            return found;
        }
    }
}
