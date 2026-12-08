import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

public final class SMBRuntimeLuaHarness {
    private SMBRuntimeLuaHarness() {
    }

    private static Object[] execute(KahluaThread thread,
            KahluaTable environment, Path source) throws Exception {
        try (BufferedReader reader = Files.newBufferedReader(
                source, StandardCharsets.UTF_8)) {
            LuaClosure closure = LuaCompiler.loadis(
                    reader, source.toString(), environment);
            Object[] result = thread.pcall(closure, new Object[0]);
            if (result.length == 0 || !Boolean.TRUE.equals(result[0])) {
                StringBuilder detail = new StringBuilder(
                        "Lua execution failed: ").append(source);
                for (Object value : result) {
                    detail.append(System.lineSeparator())
                            .append(String.valueOf(value));
                }
                throw new IllegalStateException(detail.toString());
            }
            return result;
        }
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length < 2) {
            throw new IllegalArgumentException(
                    "Expected shared health Lua followed by test sources.");
        }
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable environment = platform.newEnvironment();
        KahluaThread thread = new KahluaThread(
                System.out, platform, environment);
        thread.debugOwnerThread = Thread.currentThread();
        Object[] healthResult = execute(
                thread, environment, Path.of(arguments[0]));
        if (healthResult.length < 2
                || !(healthResult[1] instanceof KahluaTable health)) {
            throw new IllegalStateException(
                    "Shared health source did not return a Lua table.");
        }
        environment.rawset("SMB_RuntimeHealthTestModule", health);
        for (int index = 1; index < arguments.length; index++) {
            execute(thread, environment, Path.of(arguments[index]));
        }
    }
}
