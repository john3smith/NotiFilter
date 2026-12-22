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
        String json = RuleStore.encode(rules);
        byte[] bytes = new JSONObject().put("format", FORMAT).put("saved", System.currentTimeMillis())
                .put("rules", new JSONArray(json)).put("sha256", digest(json))
                .toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw new IllegalArgumentException();
        return bytes;
    }

    private static String digest(String json) throws Exception {
        return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(json.getBytes(StandardCharsets.UTF_8)), android.util.Base64.NO_WRAP);
    }

    static List<Rule> parse(byte[] bytes) throws Exception {
        JSONObject file = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (!FORMAT.equals(file.getString("format"))) throw new IOException();
        String json = file.getJSONArray("rules").toString();
        if (!digest(json).equals(file.getString("sha256"))) throw new IOException();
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
