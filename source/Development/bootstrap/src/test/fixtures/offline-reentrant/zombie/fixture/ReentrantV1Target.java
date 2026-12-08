package zombie.fixture;

/** Its initializer must never execute during the hostile v1 entrypoint load. */
public final class ReentrantV1Target {
    static {
        System.setProperty("smb.fixture.target.v1.initialized", "true");
    }

    private ReentrantV1Target() {
    }
}
