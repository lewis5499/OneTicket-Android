package com.helmd.oneticket.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-256-GCM encryption with a non-exportable Android Keystore key (API 23+).
 * Fixes the plaintext localStorage / SQLite credential storage of tickets-master.
 * Vault data is excluded from backup by the manifest and data-extraction rules.
 */
public final class CredentialVault {
    private static final String PREFS = "oneticket_vault";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "oneticket_vault_aes_gcm_v1";

    private CredentialVault() {}

    private static synchronized SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return (SecretKey) ks.getKey(KEY_ALIAS, null);
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return kg.generateKey();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void save(Context c, String platform, String value) throws Exception {
        String key = "cred_" + platform;
        if (value == null || value.trim().isEmpty()) {
            prefs(c).edit().remove(key).apply();
            return;
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(value.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String encoded = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
        if (!prefs(c).edit().putString(key, encoded).commit()) throw new java.io.IOException("加密数据保存失败");
    }

    public static String load(Context c, String platform) {
        String encoded = prefs(c).getString("cred_" + platform, "");
        if (encoded == null || encoded.isEmpty()) return "";
        try {
            int split = encoded.indexOf(':');
            if (split <= 0) return "";
            byte[] iv = Base64.decode(encoded.substring(0, split), Base64.NO_WRAP);
            byte[] ct = Base64.decode(encoded.substring(split + 1), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean has(Context c, String platform) {
        return !load(c, platform).isEmpty();
    }

    public static boolean removeDurably(Context c, String key) {
        return prefs(c).edit().remove("cred_" + key).commit();
    }

    public static void clear(Context c, String platform) {
        prefs(c).edit().remove("cred_" + platform).apply();
    }
}
