package zombie.fixture;

/** Synthetic bytecode target used only by the protocol 2 host fixture. */
public final class Target {
    private Target() {
    }

    public static int value() {
        return 42;
    }
}
