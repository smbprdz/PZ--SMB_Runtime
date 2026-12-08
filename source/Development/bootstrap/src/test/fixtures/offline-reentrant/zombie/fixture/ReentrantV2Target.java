package zombie.fixture;

/** Its initializer must never execute during the hostile v2 entrypoint load. */
public final class ReentrantV2Target {
    static {
        System.setProperty("smb.fixture.target.v2.initialized", "true");
    }

    private ReentrantV2Target() {
    }
}
