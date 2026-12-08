package zombie.network;

/** Build-only fake main used to prove dedicated detection overrides client mode. */
public final class GameServer {
    private GameServer() {
    }

    public static void main(String[] arguments) {
        System.out.println("SMB_RUNTIME_FAKE_GAMESERVER_PASS");
    }
}
