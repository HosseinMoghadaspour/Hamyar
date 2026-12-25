package ir.hamyar.assistant;

import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Small PBKDF2-HMAC-SHA256 implementation with explicit UTF-8 password bytes.
 * This avoids provider-specific char[] encoding differences across Android
 * versions, so portable backup passphrases derive the same key on every device.
 */
final class BackupKdf {

    private static final String HMAC = "HmacSHA256";
    private static final int OUTPUT_BYTES = 32;

    private BackupKdf() {
    }

    static byte[] derive(String password, byte[] salt, int iterations) throws Exception {
        if (password == null || salt == null || iterations < 1) {
            throw new IllegalArgumentException("Invalid PBKDF2 input");
        }

        byte[] passwordBytes = password.getBytes("UTF-8");
        byte[] block = Arrays.copyOf(salt, salt.length + 4);
        byte[] u = null;
        byte[] accumulator = null;
        try {
            // PBKDF2 block index 1, encoded as a 32-bit big-endian integer.
            block[block.length - 1] = 1;
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(passwordBytes, HMAC));

            u = mac.doFinal(block);
            accumulator = u.clone();
            for (int i = 1; i < iterations; i++) {
                byte[] next = mac.doFinal(u);
                Arrays.fill(u, (byte) 0);
                u = next;
                for (int j = 0; j < accumulator.length; j++) {
                    accumulator[j] ^= u[j];
                }
            }

            // One SHA-256 output block supplies the 256-bit AES key.
            return Arrays.copyOf(accumulator, OUTPUT_BYTES);
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(block, (byte) 0);
            if (u != null) {
                Arrays.fill(u, (byte) 0);
            }
            if (accumulator != null) {
                Arrays.fill(accumulator, (byte) 0);
            }
        }
    }
}
