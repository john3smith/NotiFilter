package com.local.noti_filter;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public final class RuleStore {
    private static final String PREFS = "filter_rules";
    private static final String KEY_RULES = "rules";
    private static final String KEY_PAUSED = "paused";
    private static final String LEGACY_SNOOZE = "snooze_24h";
    private static final String KEY_SORT = "sort_order";
    // Absent = legacy "," AND / ";" OR grammar; 2 = ";" AND only.
    private static final String KEY_FORMAT = "rules_format";
    private static final int LEGACY_FORMAT = 1;
    private static final int CURRENT_FORMAT = 2;
    // UI and service hold separate stores over one process-wide preferences file.
    private static final Object MIGRATION_LOCK = new Object();
    private final SharedPreferences prefs;
    private final Context app;
    private static final String KEY_CORRUPT_BACKUP = "rules_unreadable_backup";
    private String cachedJson;
    private List<Rule> cachedRules;
    private boolean cachedCorrupt;

    public RuleStore(Context context) {
        app = context.getApplicationContext();
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean isPaused() { return prefs.getBoolean(KEY_PAUSED, false); }
    public void setPaused(boolean value) { prefs.edit().putBoolean(KEY_PAUSED, value).apply(); }
    public RuleOrder.Mode sortOrder() { return RuleOrder.Mode.fromKey(prefs.getString(KEY_SORT, "newest")); }
    public void setSortOrder(RuleOrder.Mode mode) { prefs.edit().putString(KEY_SORT, mode.key).apply(); }

    public synchronized List<Rule> load() {
        synchronized (MIGRATION_LOCK) {
            boolean legacyGrammar = prefs.getInt(KEY_FORMAT, LEGACY_FORMAT) < CURRENT_FORMAT;
            if (legacyGrammar || prefs.contains(LEGACY_SNOOZE)) migrate(legacyGrammar);
        }
        String encoded = prefs.getString(KEY_RULES, "[]");
        if (encoded.equals(cachedJson) && cachedRules != null) return new ArrayList<>(cachedRules);
        List<Rule> result;
        try {
            result = parseStrict(encoded);
            cachedCorrupt = false;
        } catch (JSONException invalid) {
            // An invalid local record must never cause unrelated notifications to be removed.
            result = new ArrayList<>();
            cachedCorrupt = true;
        }
        cachedJson = encoded;
        cachedRules = new ArrayList<>(result);
        return result;
    }

    /** True when the saved rules could not be read; the UI warns before anything overwrites them. */
    public synchronized boolean hasUnreadableRules() {
        load();
        return cachedCorrupt;
    }

    /** True when an unreadable rule record was preserved before being replaced. */
    public boolean hasCorruptBackup() { return prefs.contains(KEY_CORRUPT_BACKUP); }

    /** Unique id that never collides with an existing rule, even within the same millisecond. */
    static long nextId(List<Rule> rules, long now) {
        long next = now;
        if (rules != null) for (Rule rule : rules) if (rule.id >= next) next = rule.id + 1;
        return next;
    }

    // Copy v1.0.49's preference only to rules already on this device, never to imports or new rules.
    private void migrate(boolean legacyGrammar) {
        String encoded = prefs.getString(KEY_RULES, "[]");
        boolean snooze = prefs.getBoolean(LEGACY_SNOOZE, false);
        List<Rule> existing;
        try {
            existing = parseStrict(encoded, snooze);
        } catch (JSONException invalid) {
            return; // Keep unreadable data and its original settings intact.
        }
        if (legacyGrammar) existing = RuleMigration.fromLegacy(existing);
        SharedPreferences.Editor editor = prefs.edit().remove(LEGACY_SNOOZE)
                .putInt(KEY_FORMAT, CURRENT_FORMAT);
        if (prefs.contains(KEY_RULES) && (legacyGrammar || snooze)) {
            editor.putString(KEY_RULES, encode(existing));
        }
        boolean queue = snooze && !existing.isEmpty() && prefs.contains(RuleBackupJob.URI);
        if (queue) RuleBackupJob.mark(editor, System.currentTimeMillis());
        editor.commit();
        if (queue) RuleBackupJob.schedule(app);
    }

    static List<Rule> parseStrict(String encoded) throws JSONException {
        return parseStrict(encoded, false);
    }

    private static List<Rule> parseStrict(String encoded, boolean legacySnooze) throws JSONException {
        List<Rule> result = new ArrayList<>();
        JSONArray array = new JSONArray(encoded);
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            // Missing scope becomes "all apps" and a missing toggle becomes enabled
            // with opt* defaults. Reject malformed values rather than widen a rule.
            if (!(item.get("package") instanceof String)
                    || !(item.get("phrase") instanceof String)
                    || !(item.get("enabled") instanceof Boolean)
                    || (item.has("exceptions") && !(item.get("exceptions") instanceof String))
                    || (item.has("snooze24h") && !(item.get("snooze24h") instanceof Boolean))
                    || (item.has("literal") && !(item.get("literal") instanceof Boolean))
                    || (item.has("exact") && !(item.get("exact") instanceof Boolean))
                    || (item.has("ignoreSpaces") && !(item.get("ignoreSpaces") instanceof Boolean))
                    || (item.has("matchBlank") && !(item.get("matchBlank") instanceof Boolean))
                    || (item.has("notificationKey") && !(item.get("notificationKey") instanceof String))) {
                throw new JSONException("Invalid rule scope, phrase or enabled value");
            }
            result.add(new Rule(item.getLong("id"), item.getString("package"),
                    item.optString("app"), item.getString("phrase"), item.getBoolean("enabled"),
                    item.optBoolean("literal", false), item.optBoolean("exact", false),
                    item.optString("notificationKey", null), item.optBoolean("matchBlank", false),
                    item.optString("exceptions", ""), item.optBoolean("snooze24h", legacySnooze)));
        }
        return result;
    }

    public synchronized void save(List<Rule> rules) {
        SharedPreferences.Editor editor = prefs.edit();
        String previous = prefs.getString(KEY_RULES, null);
        if (previous != null && !prefs.contains(KEY_CORRUPT_BACKUP)) {
            try {
                parseStrict(previous);
            } catch (JSONException unreadable) {
                // Keep the unreadable original instead of silently replacing it with the new list.
                editor.putString(KEY_CORRUPT_BACKUP, previous);
            }
        }
        String encoded = encode(rules);
        boolean queue = prefs.contains(RuleBackupJob.URI) && !encoded.equals(previous);
        if (queue) RuleBackupJob.mark(editor, System.currentTimeMillis());
        editor.remove(LEGACY_SNOOZE).putString(KEY_RULES, encoded).putInt(KEY_FORMAT, CURRENT_FORMAT).apply();
        if (queue) RuleBackupJob.schedule(app);
    }

    static String encode(List<Rule> rules) {
        JSONArray array = new JSONArray();
        for (Rule rule : rules) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", rule.id);
                item.put("package", rule.packageName);
                item.put("app", rule.appName);
                item.put("phrase", rule.phrase);
                if (!rule.exceptions.isEmpty()) item.put("exceptions", rule.exceptions);
                item.put("enabled", rule.enabled);
                item.put("literal", rule.literal);
                item.put("exact", rule.exact);
                // Omit false so older backups retain their canonical encoding.
                if (rule.snooze24h) item.put("snooze24h", true);
                if (rule.notificationKey != null) item.put("notificationKey", rule.notificationKey);
                else if (rule.matchBlank) item.put("matchBlank", true);
                array.put(item);
            } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }
        return array.toString();
    }

    /** Accepts canonical JSON as well as v1.0.43-v1.0.45 backups that wrote a boolean "ignoreSpaces". */
    static boolean matchesCanonicalOrLegacyIgnoreSpaces(String json, List<Rule> rules) throws JSONException {
        String canonical = encode(rules);
        if (json.equals(canonical)) return true;
        JSONArray array = new JSONArray(json);
        boolean stripped = false;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            if (item.opt("ignoreSpaces") instanceof Boolean) {
                item.remove("ignoreSpaces");
                stripped = true;
            }
        }
        return stripped && array.toString().equals(canonical);
    }
}
