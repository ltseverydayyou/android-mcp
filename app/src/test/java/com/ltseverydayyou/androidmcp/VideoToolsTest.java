package com.ltseverydayyou.androidmcp;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class VideoToolsTest {
    @Test public void catalogHasAllSixVideoTools() throws Exception {
        JSONArray catalog = Tools.catalog();
        java.util.Set<String> names = new java.util.HashSet<>();
        int count = 0;
        for (int i = 0; i < catalog.length(); i++) {
            JSONObject tool = catalog.getJSONObject(i);
            String name = tool.getString("name");
            assertTrue("Duplicate tool: " + name, names.add(name));
            if (VideoTools.handles(name)) {
                count++;
                assertFalse(tool.getJSONObject("inputSchema").getBoolean("additionalProperties"));
            }
        }
        assertEquals(6, count);
    }
    @Test public void motionReportsCorrectBoundingBoxAndMask() throws Exception {
        int[] a = {0xff000000, 0xff000000, 0xff000000, 0xff000000, 0xff000000, 0xff000000};
        int[] b = a.clone(); b[1] = 0xffffffff; b[4] = 0xffff0000;
        int[] mask = new int[6];
        JSONObject d = VideoTools.delta(a, b, 3, 2, 20, mask);
        assertEquals(2.0 / 6, d.getDouble("changed_fraction"), 0.00001);
        assertEquals("[1,0,2,2]", d.getJSONArray("changed_bbox").toString());
        assertEquals(0xffffffff, mask[1]); assertEquals(0xff000000, mask[0]);
        assertEquals(4.0 / 18, d.getDouble("mean_absolute_difference"), 0.00001);
    }
    @Test public void staticFramesHaveNoMotion() throws Exception {
        int[] a = {0xff000000, 0xffffffff};
        JSONObject d = VideoTools.delta(a, a, 2, 1, 20, null);
        assertEquals(0, d.getDouble("changed_fraction"), 0.0);
        assertTrue(d.isNull("changed_bbox"));
    }
    @Test public void rejectInvalidRangeAndType() throws Exception {
        assertEquals(2, VideoTools.integer(new JSONObject(), "fps", 2, 1, 2));
        for (Object v : new Object[]{0, 3, 1.5, "2"}) {
            try {
                VideoTools.integer(Json.obj("fps", v), "fps", 2, 1, 2);
                fail("invalid value accepted");
            } catch (IllegalArgumentException expected) {}
        }
    }
}
