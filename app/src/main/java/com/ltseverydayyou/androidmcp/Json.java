package com.ltseverydayyou.androidmcp;

import org.json.JSONArray;
import org.json.JSONObject;

final class Json {
    static JSONObject obj(Object... args) {
        JSONObject out = new JSONObject();
        try {
            for (int i = 0; i < args.length; i += 2) out.put(String.valueOf(args[i]), args[i + 1] == null ? JSONObject.NULL : args[i + 1]);
            return out;
        } catch (Exception e) { throw new IllegalArgumentException(e); }
    }
    static JSONArray arr(Object... values) {
        JSONArray out = new JSONArray();
        for (Object val : values) out.put(val);
        return out;
    }
    static String clip(CharSequence val, int max) {
        if (val == null) return "";
        String text = val.toString();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
