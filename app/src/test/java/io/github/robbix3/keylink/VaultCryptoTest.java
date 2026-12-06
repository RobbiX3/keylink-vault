package io.github.robbix3.keylink;

import org.junit.Test;
import static org.junit.Assert.*;

public class VaultCryptoTest {
    @Test
    public void roundTripEncryptDecrypt() throws Exception {
        String sample = "{\"items\":[{\"type\":\"password\",\"title\":\"Universita\",\"pass\":\"S3cur3!\"}]}";
        String env = VaultCrypto.encryptWithPassword(sample, "miaChiave123");
        assertTrue(env.contains(VaultCrypto.FORMAT_ID));
        assertFalse(env.contains("S3cur3!"));
        String dec = VaultCrypto.decryptWithPassword(env, "miaChiave123");
        assertEquals(sample, dec);
    }

    @Test
    public void wrongPasswordThrows() throws Exception {
        String env = VaultCrypto.encryptWithPassword("{\"a\":1}", "giusta");
        try {
            VaultCrypto.decryptWithPassword(env, "sbagliata");
            fail("Expected AEADBadTagException / decryption error");
        } catch (Exception expected) {
            // expected
        }
    }
}
