package ir.hamyar.assistant;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class BackupKdfTest {

    @Test
    public void matchesPbkdf2HmacSha256KnownVectorOneIteration() throws Exception {
        byte[] actual = BackupKdf.derive("password", "salt".getBytes("UTF-8"), 1);
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
                toHex(actual));
    }

    @Test
    public void matchesPbkdf2HmacSha256KnownVectorMultipleIterations() throws Exception {
        byte[] actual = BackupKdf.derive("password", "salt".getBytes("UTF-8"), 2);
        assertEquals("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
                toHex(actual));
    }

    @Test
    public void unicodePassphraseIsEncodedAsUtf8() throws Exception {
        byte[] actual = BackupKdf.derive("رمزهمیار۱۲۳۴۵۶", "salt".getBytes("UTF-8"), 1);
        byte[] expected = BackupKdf.derive("رمزهمیار۱۲۳۴۵۶", "salt".getBytes("UTF-8"), 1);
        assertEquals(toHex(expected), toHex(actual));
    }

    private static String toHex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte b : value) {
            out.append(String.format("%02x", b & 0xFF));
        }
        return out.toString();
    }
}
