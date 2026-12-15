package com.ltseverydayyou.androidmcp;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RuntimeKeysTest {
    private static final String SECRET = "test-runtime-secret";
    private final Map<String, Object> values = new HashMap<>();
    private SharedPreferences prefs;
    private SecretKey key;
    private RuntimeKeys keys;

    @Before public void setup() throws Exception {
        KeyGenerator gen = KeyGenerator.getInstance("AES");
        gen.init(256);
        key = gen.generateKey();
        prefs = (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class}, (obj, method, args) -> {
            switch (method.getName()) {
                case "getBoolean": case "getString": return values.getOrDefault(args[0], args[1]);
                case "edit": return editor();
                default: throw new UnsupportedOperationException(method.getName());
            }
        });
        keys = new RuntimeKeys(prefs, create -> key);
    }

    private SharedPreferences.Editor editor() {
        Map<String, Object> edits = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class}, (obj, method, args) -> {
            switch (method.getName()) {
                case "putBoolean": case "putString": edits.put((String) args[0], args[1]); return obj;
                case "remove": edits.put((String) args[0], null); return obj;
                case "commit": edits.forEach((name, value) -> { if (value == null) values.remove(name); else values.put(name, value); }); return true;
                default: throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    @Test public void savingIsOffByDefault() throws Exception {
        assertFalse(keys.enabled());
        assertFalse(keys.saved());
        keys.remember(SECRET);
        assertTrue(values.isEmpty());
        assertEquals(SECRET, keys.resolve("  " + SECRET + "  "));
        assertThrows(IllegalArgumentException.class, () -> keys.resolve(""));
    }

    @Test public void savedKeyIsEncryptedAndSurvivesANewInstance() throws Exception {
        keys.configure(true, SECRET);
        assertTrue(keys.enabled());
        assertTrue(keys.saved());
        assertFalse(values.containsValue(SECRET));
        assertFalse(values.get("runtimeKeySealed").toString().contains(SECRET));
        assertEquals(SECRET, new RuntimeKeys(prefs, create -> key).resolve(""));
    }

    @Test public void enablingWithoutAKeySavesTheNextConnection() throws Exception {
        keys.configure(true, "");
        assertTrue(keys.enabled());
        assertFalse(keys.saved());
        keys.remember(keys.resolve(SECRET));
        assertEquals(SECRET, keys.resolve(""));
    }

    @Test public void switchingOffDeletesTheSavedCopy() throws Exception {
        keys.configure(true, SECRET);
        keys.configure(false, "");
        assertFalse(keys.enabled());
        assertFalse(keys.saved());
        assertFalse(values.containsKey("runtimeKeySealed"));
        assertThrows(IllegalArgumentException.class, () -> new RuntimeKeys(prefs, create -> key).resolve(""));
    }

    @Test public void disabledSavingNeverUsesAnOldStoredValue() throws Exception {
        keys.configure(true, SECRET);
        values.put("saveRuntimeKey", false);
        assertFalse(keys.saved());
        assertThrows(IllegalArgumentException.class, () -> keys.resolve(""));
    }

    @Test public void pastedKeyOverridesAndReplacesASavedKey() throws Exception {
        keys.configure(true, SECRET);
        String next = "replacement-test-secret";
        assertEquals(next, keys.resolve(next));
        keys.remember(next);
        assertEquals(next, keys.resolve(""));
    }

    @Test public void encryptionUsesANewNonceForEachSave() throws Exception {
        keys.configure(true, SECRET);
        Object first = values.get("runtimeKeySealed");
        keys.configure(true, SECRET);
        assertNotEquals(first, values.get("runtimeKeySealed"));
    }

    @Test public void importedCredentialUsesEncryptedStorage() throws Exception {
        byte[] file = (SECRET + "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        keys.configure(true, RuntimeKeys.readCredential(new java.io.ByteArrayInputStream(file)));
        assertEquals(SECRET, keys.resolve(""));
        assertFalse(values.get("runtimeKeySealed").toString().contains(SECRET));
    }

    @Test public void typedKeyReplacesOnlyAfterValidation() throws Exception {
        keys.configure(true, RuntimeKeys.validate("  " + SECRET + "  "));
        for (String invalid : new String[]{"", "two words", "a\nb", "a\0b", new String(new char[8193]).replace('\0', 'x')}) {
            assertThrows(IllegalArgumentException.class, () -> keys.configure(true, RuntimeKeys.validate(invalid)));
            assertEquals(SECRET, keys.resolve(""));
        }
        keys.configure(true, RuntimeKeys.validate("another-key"));
        assertEquals("another-key", keys.resolve(""));
    }

    @Test public void credentialImportRejectsMultipleLinesAndOversizedFiles() {
        byte[] lines = "first\nsecond".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class,
            () -> RuntimeKeys.readCredential(new java.io.ByteArrayInputStream(lines)));
        byte[] oversized = new byte[8193];
        java.util.Arrays.fill(oversized, (byte) 'a');
        assertThrows(IllegalArgumentException.class,
            () -> RuntimeKeys.readCredential(new java.io.ByteArrayInputStream(oversized)));
    }

    @Test public void tamperedCiphertextIsRejectedWithoutDataLoss() throws Exception {
        keys.configure(true, SECRET);
        String[] parts = values.get("runtimeKeySealed").toString().split(":");
        byte[] bytes = Base64.getDecoder().decode(parts[2]);
        bytes[0] ^= 1;
        values.put("runtimeKeySealed", parts[0] + ":" + parts[1] + ":" + Base64.getEncoder().encodeToString(bytes));
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> keys.resolve(""));
        assertTrue(error.getMessage().contains("Import it again"));
        assertTrue(keys.saved());
    }

    @Test public void missingDeviceKeyDoesNotGenerateAReplacementOnRead() throws Exception {
        keys.configure(true, SECRET);
        RuntimeKeys unavailable = new RuntimeKeys(prefs, create -> { assertFalse(create); throw new IllegalStateException(); });
        assertThrows(IllegalStateException.class, () -> unavailable.resolve(""));
        assertTrue(unavailable.saved());
        assertEquals(SECRET, keys.resolve(""));
        unavailable.configure(false, "");
        assertFalse(unavailable.enabled());
    }
}
