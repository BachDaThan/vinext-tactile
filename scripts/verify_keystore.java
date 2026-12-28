import java.io.FileInputStream;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.util.Arrays;

/** JDK 17 PKCS12 functional validation. Passwords come from the environment,
 * never command-line arguments or source. Invalid configuration must not rotate keys. */
public class verify_keystore {
    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isEmpty()) throw new IllegalArgumentException("Missing " + name);
        return value.replaceAll("[\\r\\n]+$", "");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: java verify_keystore.java <PKCS12 path> (KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD in env)");
        char[] storePass = required("KEYSTORE_PASSWORD").toCharArray();
        char[] keyPass = required("KEY_PASSWORD").toCharArray();
        String alias = required("KEY_ALIAS").trim();
        try {
            if (!Arrays.equals(storePass, keyPass)) {
                throw new IllegalArgumentException("JDK 17 PKCS12 requires storePassword == keyPassword");
            }
            // Disable JKS auto-detection: accepting JKS as PKCS12 hides deployment mistakes.
            Security.setProperty("keystore.type.compat", "false");
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (FileInputStream input = new FileInputStream(args[0])) { store.load(input, storePass); }
            Key key = store.getKey(alias, keyPass);
            if (!(key instanceof PrivateKey) || store.getCertificateChain(alias) == null) {
                throw new IllegalArgumentException("Alias must contain a private key and certificate chain");
            }
            System.out.println("OK: PKCS12 loaded, matching passwords, private key + certificate present");
        } finally {
            Arrays.fill(storePass, '\0');
            Arrays.fill(keyPass, '\0');
        }
    }
}
