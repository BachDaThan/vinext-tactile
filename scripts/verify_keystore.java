import java.io.FileInputStream;
import java.security.Key;
import java.security.KeyStore;

/**
 * Verifies a JDK 17+ PKCS12 keystore can load the private key using the supplied
 * storePassword and keyPassword (prevents "Given final block not properly padded").
 */
public class verify_keystore {
    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            System.err.println("Usage: java verify_keystore.java <path> <storePass> <alias> <keyPass>");
            System.exit(2);
        }
        String path = args[0];
        char[] storePass = args[1].toCharArray();
        String alias = args[2];
        char[] keyPass = args[3].toCharArray();

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(path)) {
            ks.load(fis, storePass);
        }
        if (!ks.containsAlias(alias)) {
            System.err.println("ERROR: alias '" + alias + "' not found in keystore");
            System.exit(3);
        }
        Key key = ks.getKey(alias, keyPass);
        if (key == null) {
            System.err.println("ERROR: private key for alias '" + alias + "' is null");
            System.exit(4);
        }
        System.out.println("OK: PKCS12 keystore verified (alias=" + alias + ", alg=" + key.getAlgorithm() + ")");
    }
}
