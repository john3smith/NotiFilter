package com.local.noti_filter;

import android.content.Context;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** A portable snapshot. Never export the preferences file or notification history. */
final class RuleBackupFile {
    private static final int LIMIT = 4 * 1024 * 1024;
    private static final String FORMAT = "NotiFilter.rules.1";

    static byte[] create(List<Rule> rules) throws Exception {
        return create(rules, null);
    }

    static byte[] create(List<Rule> rules, String protection) throws Exception {
        String json = RuleStore.encode(rules);
        JSONObject file = new JSONObject().put("format", protection == null ? FORMAT : "NotiFilter.rules.2")
                .put("saved", System.currentTimeMillis()).put("rules", new JSONArray(json));
        if (protection != null) file.put("protect", protection);
        byte[] bytes = file.put("sha256", digest(payload(json, protection))).toString()
                .getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IllegalArgumentException();
        return bytes;
    }

    private static String payload(String json, String protection) {
        return protection == null ? json : json + "\n" + JSONObject.quote(protection);
    }

    static String protection(byte[] bytes) throws Exception {
        JSONObject file = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (FORMAT.equals(file.getString("format")) && !file.has("protect")) return null;
        if ("NotiFilter.rules.2".equals(file.getString("format")) && file.get("protect") instanceof String)
            return file.getString("protect");
        throw new IOException();
    }

    private static String digest(String json) throws Exception {
        return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(json.getBytes(StandardCharsets.UTF_8)), android.util.Base64.NO_WRAP);
    }

    static List<Rule> parse(byte[] bytes) throws Exception {
        JSONObject file = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        String protection = protection(bytes);
        String json = file.getJSONArray("rules").toString();
        if (!digest(payload(json, protection)).equals(file.getString("sha256"))) throw new IOException();
        List<Rule> rules = RuleStore.parseStrict(json);
        if (!RuleStore.matchesCanonicalOrLegacyIgnoreSpaces(json, rules)) throw new IOException();
        HashSet<Long> ids = new HashSet<>();
        for (Rule rule : rules) {
            if (rule.id == Long.MAX_VALUE || !ids.add(rule.id)) throw new IOException();
        }
        return rules;
    }

    static byte[] read(Context app, Uri uri) throws IOException {
        try (InputStream in = app.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            int n;
            while ((n = in.read(block)) != -1) {
                if (out.size() + n > LIMIT) throw new IOException();
                out.write(block, 0, n);
            }
            return out.toByteArray();
        }
    }

    static void write(Context app, Uri uri, byte[] bytes) throws IOException {
        try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException();
            out.write(bytes);
        }
        if (!Arrays.equals(bytes, read(app, uri))) throw new IOException();
    }
}
