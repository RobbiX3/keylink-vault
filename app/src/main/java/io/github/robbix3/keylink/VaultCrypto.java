package io.github.robbix3.keylink;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure Java PBKDF2WithHmacSHA256 + AES-256-GCM helper for encrypted backup files (.klvault).
 */
public final class VaultCrypto {

    public static final String FORMAT_ID = "keylink-vault-enc";
    private static final int ITERATIONS = 120_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private VaultCrypto() {}

    public static String encryptWithPassword(String plaintext, String password) throws Exception {
        if (plaintext == null) throw new IllegalArgumentException("Plaintext missing");
        if (password == null || password.isEmpty()) throw new IllegalArgumentException("Password required");

        SecureRandom rng = new SecureRandom();
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        rng.nextBytes(salt);
        rng.nextBytes(iv);

        SecretKeySpec key = deriveKey(password, salt, ITERATIONS);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

        return "{\n"
                + "  \"format\": \"" + FORMAT_ID + "\",\n"
                + "  \"v\": 1,\n"
                + "  \"iter\": " + ITERATIONS + ",\n"
                + "  \"salt\": \"" + bytesToHex(salt) + "\",\n"
                + "  \"iv\": \"" + bytesToHex(iv) + "\",\n"
                + "  \"cipher\": \"" + bytesToHex(encrypted) + "\"\n"
                + "}\n";
    }

    public static String decryptWithPassword(String envelopeJson, String password) throws Exception {
        if (envelopeJson == null || envelopeJson.trim().isEmpty()) {
            throw new IllegalArgumentException("Backup vuoto");
        }
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Inserisci la password del backup");
        }
        String fmt = extractStr(envelopeJson, "format");
        if (!FORMAT_ID.equals(fmt)) {
            throw new IllegalArgumentException("Formato backup cifrato non valido");
        }
        int iter = extractInt(envelopeJson, "iter", ITERATIONS);
        byte[] salt = hexToBytes(extractStr(envelopeJson, "salt"));
        byte[] iv = hexToBytes(extractStr(envelopeJson, "iv"));
        byte[] encrypted = hexToBytes(extractStr(envelopeJson, "cipher"));

        SecretKeySpec key = deriveKey(password, salt, iter);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        byte[] plain = cipher.doFinal(encrypted);
        return new String(plain, StandardCharsets.UTF_8);
    }

    private static String extractStr(String json, String key) {
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]*)\"");
        Matcher m = p.matcher(json);
        if (!m.find()) throw new IllegalArgumentException("Campo mancante: " + key);
        return m.group(1);
    }

    private static int extractInt(String json, String key, int defVal) {
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(\\d+)");
        Matcher m = p.matcher(json);
        return m.find() ? Integer.parseInt(m.group(1)) : defVal;
    }

    private static SecretKeySpec deriveKey(String password, byte[] salt, int iter) throws Exception {
        SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iter, KEY_BITS);
        byte[] raw = skf.generateSecret(spec).getEncoded();
        return new SecretKeySpec(raw, "AES");
    }

    static String bytesToHex(byte[] bytes) {
        char[] hexChars = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hexChars[i * 2] = digits[v >>> 4];
            hexChars[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(hexChars);
    }

    static byte[] hexToBytes(String s) {
        int len = s.length();
        if (len % 2 != 0) throw new IllegalArgumentException("Invalid hex length");
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(s.charAt(i), 16);
            int lo = Character.digit(s.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex char");
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }
}
