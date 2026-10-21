package com.ltseverydayyou.androidmcp;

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

final class RuntimeKeys {
    private static final String ALIAS = "android-mcp-runtime-key";
    private static final String FLAG = "saveRuntimeKey";
    private static final String VALUE = "runtimeKeySealed";
    private final SharedPreferences prefs;
    private final KeySource source;

    interface KeySource { SecretKey get(boolean create) throws Exception; }

    RuntimeKeys(SharedPreferences prefs) { this(prefs, RuntimeKeys::deviceKey); }
    RuntimeKeys(SharedPreferences prefs, KeySource source) { this.prefs = prefs; this.source = source; }

    synchronized boolean enabled() { return prefs.getBoolean(FLAG, false); }
    synchronized boolean saved() { return enabled() && !prefs.getString(VALUE, "").isEmpty(); }

    synchronized void configure(boolean enabled, String typed) throws Exception {
        SharedPreferences.Editor edit = prefs.edit();
        if (!enabled) edit.remove(VALUE);
        else if (typed != null && !typed.trim().isEmpty()) edit.putString(VALUE, seal(typed.trim()));
        if (!edit.putBoolean(FLAG, enabled).commit()) throw new IllegalStateException("Couldn't save the key setting. Please try again.");
    }

    synchronized void remember(String key) throws Exception {
        if (enabled()) configure(true, key);
    }

    synchronized String resolve(String typed) throws Exception {
        if (typed != null && !typed.trim().isEmpty()) return typed.trim();
        if (!saved()) throw new IllegalArgumentException("Paste a runtime API key first.");
        try {
            String[] parts = prefs.getString(VALUE, "").split(":", -1);
            if (parts.length != 3 || !"1".equals(parts[0])) throw new IllegalArgumentException();
            byte[] iv = Base64.getDecoder().decode(parts[1]);
            if (iv.length != 12) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, source.get(false), new GCMParameterSpec(128, iv));
            cipher.updateAAD(ALIAS.getBytes(StandardCharsets.UTF_8));
            return new String(cipher.doFinal(Base64.getDecoder().decode(parts[2])), StandardCharsets.UTF_8);
        } catch (Exception e) {
            prefs.edit().remove(VALUE).commit();
            throw new IllegalStateException("The saved runtime key couldn't be read. Paste your key again.");
        }
    }

    private String seal(String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, source.get(true));
        cipher.updateAAD(ALIAS.getBytes(StandardCharsets.UTF_8));
        return "1:" + Base64.getEncoder().encodeToString(cipher.getIV()) + ":"
            + Base64.getEncoder().encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)));
    }

    private static SecretKey deviceKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException("Saved key unavailable");
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return gen.generateKey();
    }
}
