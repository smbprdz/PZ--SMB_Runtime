import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;

public final class SMBRuntimeBootstrapSigner {
    private SMBRuntimeBootstrapSigner() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length < 3 || arguments.length % 2 == 0) {
            throw new IllegalArgumentException(
                    "usage: public-key-output manifest signature [manifest signature ...]");
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        KeyPair keyPair = generator.generateKeyPair();
        Files.writeString(Path.of(arguments[0]),
                Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded())
                        + "\n",
                StandardCharsets.US_ASCII);
        for (int index = 1; index < arguments.length; index += 2) {
            byte[] manifest = Files.readAllBytes(Path.of(arguments[index]));
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(keyPair.getPrivate());
            signer.update(manifest);
            byte[] signature = signer.sign();
            Files.writeString(Path.of(arguments[index + 1]),
                    Base64.getEncoder().encodeToString(signature) + "\n",
                    StandardCharsets.US_ASCII);
        }
    }
}
