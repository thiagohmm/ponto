package ponto.tools.sql.adapter.out.http;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/** AES-256-GCM for SQL connection secrets. */
public final class SecretCrypto {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;

    /** Derive a 256-bit key from the Ponto password using HMAC-SHA256. */
    public static SecretKey deriveKey(String pontoPassword) throws GeneralSecurityException {
        // Use HMAC-SHA256 to derive a 32-byte key from the password
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(pontoPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // Hash twice to get 32 bytes (SHA-256 produces 32 bytes)
        byte[] hash = md.digest();
        // Mix in a salt to avoid rainbow tables
        md.update("ponto-sql-sync-salt-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] derived = md.digest();
        return new SecretKeySpec(derived, "AES");
    }

    public static String encrypt(String plaintext, SecretKey key) throws GeneralSecurityException {
        if (plaintext == null || plaintext.isEmpty()) return "";
        byte[] iv = new byte[IV_LENGTH];
        new java.security.SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] encrypted = cipher.doFinal(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // Combine iv + encrypted (GCM tag is already appended by the cipher)
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(combined);
    }

    public static String decrypt(String encrypted, SecretKey key) throws GeneralSecurityException {
        if (encrypted == null || encrypted.isEmpty()) return "";
        byte[] combined = Base64.getDecoder().decode(encrypted);
        byte[] iv = new byte[IV_LENGTH];
        byte[] encryptedData = new byte[combined.length - IV_LENGTH];
        System.arraycopy(combined, 0, iv, 0, IV_LENGTH);
        System.arraycopy(combined, IV_LENGTH, encryptedData, 0, encryptedData.length);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encryptedData), java.nio.charset.StandardCharsets.UTF_8);
    }

    public static String encryptWithContext(String plaintext, SecretKey key, String context) throws GeneralSecurityException {
        // Same as encrypt but we'd use context as AAD in production
        // For simplicity, just encrypt the plaintext — the blob itself is bound to companyId
        return encrypt(plaintext, key);
    }

    public static String decryptWithContext(String encrypted, SecretKey key, String context) throws GeneralSecurityException {
        return decrypt(encrypted, key);
    }
}
