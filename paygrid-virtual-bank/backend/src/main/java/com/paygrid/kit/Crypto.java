package com.paygrid.kit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public final class Crypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int ITERATIONS = 600_000;
    private Crypto() {}

    public static String token(String prefix) {
        byte[] b = new byte[24];
        RANDOM.nextBytes(b);
        return prefix + HexFormat.of().formatHex(b);
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static String hmac(String secret, String data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(m.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    public static boolean same(String a, String b) {
        return a != null && b != null
                && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** PBKDF2-HMAC-SHA256 password hash, stored as iterations:salt:hash. */
    public static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return ITERATIONS + ":" + Base64.getEncoder().encodeToString(salt) + ":"
                + Base64.getEncoder().encodeToString(pbkdf2(password, salt, ITERATIONS));
    }

    public static boolean checkPassword(String password, String stored) {
        if (stored == null) return false;
        String[] p = stored.split(":");
        return MessageDigest.isEqual(Base64.getDecoder().decode(p[2]),
                pbkdf2(password, Base64.getDecoder().decode(p[1]), Integer.parseInt(p[0])));
    }

    private static final String DUMMY_HASH = hashPassword("not-a-real-password");

    /** Checks a password and spends the same time whether or not the account exists, so timing does not reveal it. */
    public static boolean verify(String password, String storedOrNull) {
        boolean ok = checkPassword(password, storedOrNull == null ? DUMMY_HASH : storedOrNull);
        return storedOrNull != null && ok;
    }

    private static javax.crypto.spec.SecretKeySpec aesKey(String secret) {
        try {
            return new javax.crypto.spec.SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)), "AES");
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** AES-256-GCM with a random nonce, stored as enc:v1:nonce:ciphertext. */
    public static String encrypt(String secret, String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, aesKey(secret), new GCMParameterSpec(128, iv));
            return "enc:v1:" + Base64.getEncoder().encodeToString(iv) + ":"
                    + Base64.getEncoder().encodeToString(c.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    /** Decrypts enc:v1 values. Anything else is returned unchanged, so rows written before encryption still work. */
    public static String decrypt(String secret, String stored) {
        if (stored == null || !stored.startsWith("enc:v1:")) return stored;
        try {
            String[] p = stored.split(":");
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, aesKey(secret), new GCMParameterSpec(128, Base64.getDecoder().decode(p[2])));
            return new String(c.doFinal(Base64.getDecoder().decode(p[3])), StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException("cannot decrypt stored secret (wrong key?)"); }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(new PBEKeySpec(password.toCharArray(), salt, iterations, 256)).getEncoded();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
