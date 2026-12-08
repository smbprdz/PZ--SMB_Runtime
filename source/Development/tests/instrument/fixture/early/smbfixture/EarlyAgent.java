package smbfixture;

import java.lang.instrument.Instrumentation;

/**
 * Bridge suite stand-in for a third-party startup agent (ZombieBuddy, for one)
 * that runs its premain before the SMB Runtime bridge and loads a game class
 * there. It only loads, without initializing, the class named by
 * smb.fixture.early.class.
 */
public final class EarlyAgent {
    private EarlyAgent() {
    }

    public static void premain(String arguments, Instrumentation instrumentation) {
        String name = System.getProperty("smb.fixture.early.class", "");
        if (name.isEmpty()) {
            return;
        }
        try {
            Class.forName(name, false, ClassLoader.getSystemClassLoader());
            System.err.println("SMB_EARLY_AGENT loaded=" + name);
        } catch (Throwable throwable) {
            System.err.println("SMB_EARLY_AGENT failed=" + name + " "
                    + throwable.getClass().getName());
        }
    }
}
