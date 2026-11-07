package com.ltseverydayyou.androidmcp;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TermuxSetupTest {
    private final Map<String, String> values = new HashMap<>();
    private SharedPreferences prefs;
    private TermuxSetup setup;
    @Before public void create() {
        prefs = (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class}, (obj, method, args) -> {
            if (method.getName().equals("getString")) return values.getOrDefault((String) args[0], (String) args[1]);
            if (method.getName().equals("edit")) return editor();
            throw new UnsupportedOperationException(method.getName());
        });
        setup = new TermuxSetup(prefs);
    }
    private SharedPreferences.Editor editor() {
        Map<String, String> edits = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(), new Class<?>[]{SharedPreferences.Editor.class}, (obj, method, args) -> {
            if (method.getName().equals("putString")) { edits.put((String) args[0], (String) args[1]); return obj; }
            if (method.getName().equals("apply")) { values.putAll(edits); return null; }
            throw new UnsupportedOperationException(method.getName());
        });
    }
    @Test public void freshInstallIsUnverified() {
        assertEquals("unknown", setup.state()); setup.require();
    }
    @Test public void missingExternalPermissionStopsRepeatedLaunchesAfterRestart() {
        assertTrue(setup.record(2, -1, "RunCommandService requires allow-external-apps to be true"));
        assertEquals("blocked", setup.state());
        assertThrows(IllegalStateException.class, setup::require);
        assertThrows(IllegalStateException.class, new TermuxSetup(prefs)::require);
    }
    @Test public void explicitRetryDoesNotClaimSuccessBeforeAResult() {
        setup.record(2, -1, "allow-external-apps"); setup.retry();
        assertEquals("unknown", setup.state()); setup.require();
        setup.record(-1, 0, ""); assertEquals("verified", setup.state());
    }
    @Test public void aScriptErrorStillProvesThatTermuxAllowedExecution() {
        setup.record(-1, 7, ""); assertEquals("verified", setup.state());
    }
    @Test public void unrelatedErrorsDoNotMisidentifyTheMissingSetting() {
        assertFalse(setup.record(4, -1, "Working directory does not exist"));
        assertEquals("unknown", setup.state());
        assertFalse(setup.record(-1, 1, "allow-external-apps"));
        assertEquals("verified", setup.state());
    }
    @Test public void aPreviouslyVerifiedConnectionCanBecomeBlocked() {
        setup.record(-1, 0, "");
        setup.record(2, -1, "allow-external-apps");
        assertThrows(IllegalStateException.class, setup::require);
    }
    @Test public void intentionallyDisablingExternalAppsBlocksCommandsUntilReenabled() {
        setup.disable(); assertEquals("disabled", setup.state());
        assertThrows(IllegalStateException.class, setup::require);
        setup.retry(); setup.record(-1, 0, ""); assertEquals("verified", setup.state());
    }
}
