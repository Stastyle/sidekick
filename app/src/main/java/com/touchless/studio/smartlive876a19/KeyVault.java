package com.touchless.studio.smartlive876a19;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The API key, encrypted with a key that lives in the Android Keystore: it never sits on disk as plain text and is never logged. */
final class KeyVault {
    private static final String ALIAS = "smart_live_api_key_v1";
    private static final String FILE = "vault";
    private static String cached;

    private KeyVault() {}

    private static SecretKey secret() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(ALIAS, null);
        if (k != null) return k;
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return gen.generateKey();
    }

    static synchronized void save(Context c, String value) {
        String v = value == null ? "" : value.trim();
        SharedPreferences.Editor e = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit();
        cached = v;
        if (v.isEmpty()) {
            e.clear().apply();
            return;
        }
        try {
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(Cipher.ENCRYPT_MODE, secret());
            byte[] ct = aes.doFinal(v.getBytes(StandardCharsets.UTF_8));
            e.putString("ct", Base64.getEncoder().encodeToString(ct))
                    .putString("iv", Base64.getEncoder().encodeToString(aes.getIV()))
                    .apply();
        } catch (Exception ex) {
            // No keystore: the key stays in memory for this run only, never as plain text on disk.
            e.clear().apply();
        }
    }

    static synchronized String get(Context c) {
        if (cached != null) return cached;
        SharedPreferences p = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        String ct = p.getString("ct", ""), iv = p.getString("iv", "");
        String out = "";
        if (!ct.isEmpty() && !iv.isEmpty()) {
            try {
                Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
                aes.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.getDecoder().decode(iv)));
                out = new String(aes.doFinal(Base64.getDecoder().decode(ct)), StandardCharsets.UTF_8);
            } catch (Exception ignored) {
            }
        }
        cached = out;
        return out;
    }
}
