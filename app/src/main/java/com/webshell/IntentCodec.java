package com.webshell;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Converts between the JSON intent format used by the page and real
 * Android Intent/Bundle objects. See README for the format.
 */
final class IntentCodec {
    private IntentCodec() {
    }

    static Intent fromJson(JSONObject spec) throws JSONException {
        Intent intent = new Intent();

        String action = spec.optString("action", null);
        if (action != null) {
            intent.setAction(action);
        }

        String data = spec.optString("data", null);
        String type = spec.optString("type", null);
        if (data != null && type != null) {
            intent.setDataAndType(Uri.parse(data), type);
        } else if (data != null) {
            intent.setData(Uri.parse(data));
        } else if (type != null) {
            intent.setType(type);
        }

        String pkg = spec.optString("package", null);
        if (pkg != null) {
            intent.setPackage(pkg);
        }

        Object component = spec.opt("component");
        if (component instanceof String) {
            ComponentName name = ComponentName.unflattenFromString((String) component);
            if (name == null) {
                throw new JSONException("invalid component: " + component);
            }
            intent.setComponent(name);
        } else if (component instanceof JSONObject) {
            JSONObject c = (JSONObject) component;
            intent.setComponent(new ComponentName(
                    c.getString("package"),
                    c.has("class") ? c.getString("class") : c.getString("className")));
        }

        JSONArray categories = spec.optJSONArray("categories");
        if (categories != null) {
            for (int i = 0; i < categories.length(); i++) {
                intent.addCategory(categories.getString(i));
            }
        }

        Object flags = spec.opt("flags");
        if (flags instanceof Number) {
            intent.addFlags(((Number) flags).intValue());
        } else if (flags instanceof JSONArray) {
            JSONArray array = (JSONArray) flags;
            for (int i = 0; i < array.length(); i++) {
                Object flag = array.get(i);
                if (flag instanceof Number) {
                    intent.addFlags(((Number) flag).intValue());
                } else {
                    intent.addFlags(flagByName(String.valueOf(flag)));
                }
            }
        }

        JSONArray clipData = spec.optJSONArray("clipData");
        if (clipData != null && clipData.length() > 0) {
            ClipData clip = ClipData.newRawUri(
                    "web-shell", Uri.parse(clipData.getString(0)));
            for (int i = 1; i < clipData.length(); i++) {
                clip.addItem(new ClipData.Item(Uri.parse(clipData.getString(i))));
            }
            intent.setClipData(clip);
        }

        JSONObject extras = spec.optJSONObject("extras");
        if (extras != null) {
            intent.putExtras(bundleFromJson(extras));
        }
        return intent;
    }

    static JSONObject resultToJson(int resultCode, Intent data) throws JSONException {
        JSONObject result = new JSONObject();
        result.put("resultCode", resultCode);
        if (data == null) {
            result.put("data", JSONObject.NULL);
            result.put("type", JSONObject.NULL);
            result.put("extras", new JSONObject());
            return result;
        }
        result.put("data", data.getData() != null
                ? data.getData().toString() : JSONObject.NULL);
        result.put("type", data.getType() != null
                ? data.getType() : JSONObject.NULL);
        Bundle extras = data.getExtras();
        result.put("extras", extras != null ? bundleToJson(extras) : new JSONObject());
        return result;
    }

    private static Bundle bundleFromJson(JSONObject json) throws JSONException {
        Bundle bundle = new Bundle();
        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            putValue(bundle, key, json.get(key));
        }
        return bundle;
    }

    private static void putValue(Bundle bundle, String key, Object value) throws JSONException {
        if (value == null || value == JSONObject.NULL) {
            return;
        }
        if (value instanceof String) {
            bundle.putString(key, (String) value);
        } else if (value instanceof Boolean) {
            bundle.putBoolean(key, (Boolean) value);
        } else if (value instanceof Integer) {
            bundle.putInt(key, (Integer) value);
        } else if (value instanceof Long) {
            bundle.putLong(key, (Long) value);
        } else if (value instanceof Double || value instanceof Float) {
            bundle.putDouble(key, ((Number) value).doubleValue());
        } else if (value instanceof JSONArray) {
            putArray(bundle, key, (JSONArray) value);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            if (object.has("$type")) {
                putTyped(bundle, key, object);
            } else {
                bundle.putBundle(key, bundleFromJson(object));
            }
        } else {
            bundle.putString(key, String.valueOf(value));
        }
    }

    /** Explicit type override: { "$type": "long", "value": 123 }. */
    private static void putTyped(Bundle bundle, String key, JSONObject object)
            throws JSONException {
        String type = object.getString("$type");
        Object value = object.get("value");
        if ("int".equals(type)) {
            bundle.putInt(key, ((Number) value).intValue());
        } else if ("long".equals(type)) {
            bundle.putLong(key, ((Number) value).longValue());
        } else if ("double".equals(type)) {
            bundle.putDouble(key, ((Number) value).doubleValue());
        } else if ("float".equals(type)) {
            bundle.putFloat(key, ((Number) value).floatValue());
        } else if ("boolean".equals(type)) {
            bundle.putBoolean(key, (Boolean) value);
        } else if ("string".equals(type)) {
            bundle.putString(key, String.valueOf(value));
        } else if ("uri".equals(type)) {
            bundle.putParcelable(key, Uri.parse(String.valueOf(value)));
        } else if ("uriArray".equals(type)) {
            JSONArray array = (JSONArray) value;
            Uri[] uris = new Uri[array.length()];
            for (int i = 0; i < array.length(); i++) {
                uris[i] = Uri.parse(array.getString(i));
            }
            bundle.putParcelableArray(key, uris);
        } else if ("uriList".equals(type)) {
            JSONArray array = (JSONArray) value;
            ArrayList<Uri> uris = new ArrayList<Uri>();
            for (int i = 0; i < array.length(); i++) {
                uris.add(Uri.parse(array.getString(i)));
            }
            bundle.putParcelableArrayList(key, uris);
        } else if ("stringArray".equals(type)) {
            bundle.putStringArray(key, toStringArray((JSONArray) value));
        } else if ("intArray".equals(type)) {
            JSONArray array = (JSONArray) value;
            int[] ints = new int[array.length()];
            for (int i = 0; i < array.length(); i++) {
                ints[i] = array.getInt(i);
            }
            bundle.putIntArray(key, ints);
        } else if ("longArray".equals(type)) {
            JSONArray array = (JSONArray) value;
            long[] longs = new long[array.length()];
            for (int i = 0; i < array.length(); i++) {
                longs[i] = array.getLong(i);
            }
            bundle.putLongArray(key, longs);
        } else if ("doubleArray".equals(type)) {
            JSONArray array = (JSONArray) value;
            double[] doubles = new double[array.length()];
            for (int i = 0; i < array.length(); i++) {
                doubles[i] = array.getDouble(i);
            }
            bundle.putDoubleArray(key, doubles);
        } else if ("booleanArray".equals(type)) {
            JSONArray array = (JSONArray) value;
            boolean[] booleans = new boolean[array.length()];
            for (int i = 0; i < array.length(); i++) {
                booleans[i] = array.getBoolean(i);
            }
            bundle.putBooleanArray(key, booleans);
        } else {
            throw new JSONException("unknown $type: " + type);
        }
    }

    /** Homogeneous JSON arrays become typed Java arrays. */
    private static void putArray(Bundle bundle, String key, JSONArray array)
            throws JSONException {
        if (array.length() == 0) {
            bundle.putStringArray(key, new String[0]);
            return;
        }
        boolean allString = true;
        boolean allBoolean = true;
        boolean allInt = true;
        boolean allLong = true;
        boolean allNumber = true;
        for (int i = 0; i < array.length(); i++) {
            Object item = array.get(i);
            allString &= item instanceof String;
            allBoolean &= item instanceof Boolean;
            allInt &= item instanceof Integer;
            allLong &= item instanceof Integer || item instanceof Long;
            allNumber &= item instanceof Number;
        }
        if (allString) {
            bundle.putStringArray(key, toStringArray(array));
        } else if (allBoolean) {
            boolean[] booleans = new boolean[array.length()];
            for (int i = 0; i < array.length(); i++) {
                booleans[i] = array.getBoolean(i);
            }
            bundle.putBooleanArray(key, booleans);
        } else if (allInt) {
            int[] ints = new int[array.length()];
            for (int i = 0; i < array.length(); i++) {
                ints[i] = array.getInt(i);
            }
            bundle.putIntArray(key, ints);
        } else if (allLong) {
            long[] longs = new long[array.length()];
            for (int i = 0; i < array.length(); i++) {
                longs[i] = array.getLong(i);
            }
            bundle.putLongArray(key, longs);
        } else if (allNumber) {
            double[] doubles = new double[array.length()];
            for (int i = 0; i < array.length(); i++) {
                doubles[i] = array.getDouble(i);
            }
            bundle.putDoubleArray(key, doubles);
        } else {
            ArrayList<String> strings = new ArrayList<String>();
            for (int i = 0; i < array.length(); i++) {
                strings.add(String.valueOf(array.get(i)));
            }
            bundle.putStringArrayList(key, strings);
        }
    }

    private static String[] toStringArray(JSONArray array) throws JSONException {
        String[] strings = new String[array.length()];
        for (int i = 0; i < array.length(); i++) {
            strings[i] = array.getString(i);
        }
        return strings;
    }

    private static JSONObject bundleToJson(Bundle bundle) throws JSONException {
        JSONObject json = new JSONObject();
        for (String key : bundle.keySet()) {
            Object value;
            try {
                value = bundle.get(key);
            } catch (RuntimeException e) {
                // Parcelable from another app whose class we cannot load.
                json.put(key, "<unreadable: " + e.getClass().getSimpleName() + ">");
                continue;
            }
            json.put(key, valueToJson(value));
        }
        return json;
    }

    private static Object valueToJson(Object value) throws JSONException {
        if (value == null) {
            return JSONObject.NULL;
        }
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Uri || value instanceof CharSequence) {
            return value.toString();
        }
        if (value instanceof Bundle) {
            return bundleToJson((Bundle) value);
        }
        if (value instanceof List) {
            JSONArray array = new JSONArray();
            for (Object item : (List<?>) value) {
                array.put(valueToJson(item));
            }
            return array;
        }
        if (value.getClass().isArray()) {
            JSONArray array = new JSONArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                array.put(valueToJson(Array.get(value, i)));
            }
            return array;
        }
        return String.valueOf(value);
    }

    private static final Map<String, Integer> FLAGS = new HashMap<String, Integer>();

    static {
        FLAGS.put("GRANT_READ_URI_PERMISSION", Intent.FLAG_GRANT_READ_URI_PERMISSION);
        FLAGS.put("GRANT_WRITE_URI_PERMISSION", Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        FLAGS.put("GRANT_PERSISTABLE_URI_PERMISSION",
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        FLAGS.put("GRANT_PREFIX_URI_PERMISSION", Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        FLAGS.put("NEW_TASK", Intent.FLAG_ACTIVITY_NEW_TASK);
        FLAGS.put("CLEAR_TOP", Intent.FLAG_ACTIVITY_CLEAR_TOP);
        FLAGS.put("SINGLE_TOP", Intent.FLAG_ACTIVITY_SINGLE_TOP);
        FLAGS.put("CLEAR_TASK", Intent.FLAG_ACTIVITY_CLEAR_TASK);
        FLAGS.put("NO_HISTORY", Intent.FLAG_ACTIVITY_NO_HISTORY);
        FLAGS.put("EXCLUDE_FROM_RECENTS", Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        FLAGS.put("MULTIPLE_TASK", Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        FLAGS.put("FORWARD_RESULT", Intent.FLAG_ACTIVITY_FORWARD_RESULT);
        FLAGS.put("PREVIOUS_IS_TOP", Intent.FLAG_ACTIVITY_PREVIOUS_IS_TOP);
        FLAGS.put("BROUGHT_TO_FRONT", Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT);
        FLAGS.put("RESET_TASK_IF_NEEDED", Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        FLAGS.put("LAUNCHED_FROM_HISTORY", Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
        FLAGS.put("REORDER_TO_FRONT", Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        FLAGS.put("NO_ANIMATION", Intent.FLAG_ACTIVITY_NO_ANIMATION);
        FLAGS.put("NO_USER_ACTION", Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        FLAGS.put("TASK_ON_HOME", Intent.FLAG_ACTIVITY_TASK_ON_HOME);
    }

    private static int flagByName(String name) throws JSONException {
        String key = name.toUpperCase();
        if (key.startsWith("FLAG_ACTIVITY_")) {
            key = key.substring("FLAG_ACTIVITY_".length());
        } else if (key.startsWith("FLAG_")) {
            key = key.substring("FLAG_".length());
        }
        Integer flag = FLAGS.get(key);
        if (flag == null) {
            throw new JSONException("unknown flag: " + name);
        }
        return flag;
    }
}
