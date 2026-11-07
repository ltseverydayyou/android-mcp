package com.ltseverydayyou.androidmcp;

import java.io.StringReader;
import java.util.Properties;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TermuxPropsTest {
    @Test public void missingValueDefaultsOffAndCanBeEnabled() throws Exception {
        assertFalse(TermuxProps.read(""));
        assertTrue(TermuxProps.read(TermuxProps.write("", true)));
    }
    @Test public void preservesCommentsOtherSettingsAndCrLf() throws Exception {
        String input = "# my settings\r\nextra-keys = [[CTRL,ALT]]\r\nallow-external-apps = false\r\n";
        String out = TermuxProps.write(input, true);
        assertTrue(out.startsWith("# my settings\r\nextra-keys = [[CTRL,ALT]]\r\n"));
        assertFalse(out.replace("\r\n", "").contains("\n"));
        assertTrue(TermuxProps.read(out));
    }
    @Test public void handlesDuplicatesAndDisablingWithoutGrowingTheFile() throws Exception {
        String out = TermuxProps.write("allow-external-apps=true\nallow-external-apps:false\n", true);
        assertEquals(1, out.lines().filter(l -> l.startsWith("allow-external-apps")).count());
        String off = TermuxProps.write(out, false);
        assertFalse(TermuxProps.read(off)); assertEquals(out, TermuxProps.write(off, true));
    }
    @Test public void removesOldMultilinePropertyWithoutChangingOtherProperties() throws Exception {
        String input = "allow-external-apps = tr\\\n  ue\ncolor = blue\n";
        String out = TermuxProps.write(input, false);
        assertTrue(out.contains("color = blue\n")); assertFalse(out.contains("  ue"));
        assertFalse(TermuxProps.read(out));
    }
    @Test public void keyTextInsideAnotherMultilineValueIsPreserved() throws Exception {
        String input = "extra-keys = hello\\\nallow-external-apps = inside-keyboard\n# comment \\\nallow-external-apps=false\n";
        Properties before = new Properties(); before.load(new StringReader(input));
        String out = TermuxProps.write(input, true);
        Properties after = new Properties(); after.load(new StringReader(out));
        assertEquals(before.getProperty("extra-keys"), after.getProperty("extra-keys"));
        assertTrue(TermuxProps.read(out));
    }
    @Test public void keepsAFileWithoutAFinalNewlineValid() throws Exception {
        String out = TermuxProps.write("bell-character = ignore", true);
        assertTrue(out.startsWith("bell-character = ignore\n")); assertTrue(TermuxProps.read(out));
    }
    @Test public void danglingContinuationDoesNotAbsorbTheNewSetting() throws Exception {
        String input = "color = blue\\";
        Properties before = new Properties(); before.load(new StringReader(input));
        String out = TermuxProps.write(input, true);
        Properties after = new Properties(); after.load(new StringReader(out));
        assertEquals(before.getProperty("color"), after.getProperty("color"));
        assertTrue(TermuxProps.read(out));
    }
}
