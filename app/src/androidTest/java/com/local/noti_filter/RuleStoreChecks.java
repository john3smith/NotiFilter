package com.local.noti_filter;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Real Android JSON/preferences semantics; never runs against the installed user package. */
final class RuleStoreChecks {
    private static final String BACKUP = "rules_unreadable_backup";
    static String run(Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("filter_rules", Context.MODE_PRIVATE);
        boolean hadSnooze = prefs.contains("snooze_24h");
        boolean oldSnooze = prefs.getBoolean("snooze_24h", false);
        int oldFormat = prefs.getInt("rules_format", -1);
        boolean hadRules = prefs.contains("rules");
        String before = prefs.getString("rules", "[]");
        boolean hadBackup = prefs.contains(BACKUP);
        String backupBefore = prefs.getString(BACKUP, null);
        RuleStore ui = new RuleStore(context), service = new RuleStore(context);
        int rejected = 0;
        List<String> failures = new ArrayList<>();
        try {
            for (boolean on : new boolean[]{false, true}) {
                String old = new JSONArray().put(valid().put("phrase", "a;b"))
                        .put(valid().put("id", 78).put("enabled", false)).toString();
                prefs.edit().putInt("rules_format", 2).putString("rules", old)
                        .putBoolean("snooze_24h", on).commit();
                List<Rule> migrated = service.load();
                if (migrated.size() != 2 || migrated.get(0).snooze24h != on || migrated.get(1).snooze24h != on
                        || migrated.get(1).enabled || prefs.contains("snooze_24h"))
                    throw new AssertionError("Legacy snooze migration");
                migrated.add(new Rule(79, "", "", "new", true));
                ui.save(migrated);
                if (service.load().get(2).snooze24h || service.load().get(0).snooze24h != on
                        || !service.load().get(0).phrase.equals("a;b"))
                    throw new AssertionError("Snooze leaked or changed grammar");
            }
            // Nulls, absent members and JSON coercions must not widen package/enable/text scope.
            String[] fields = {"package", "phrase", "enabled"};
            Object[][] invalid = {{null, JSONObject.NULL, 123, false},
                                  {null, JSONObject.NULL, 123, true},
                                  {null, JSONObject.NULL, "true", 1}};
            for (int field = 0; field < fields.length; field++) {
                for (Object value : invalid[field]) {
                    JSONObject item = valid();
                    if (value == null) item.remove(fields[field]); else item.put(fields[field], value);
                    String raw = new JSONArray().put(item).toString();
                    if (!prefs.edit().putString("rules", raw).commit()) throw new AssertionError("Fixture write failed");
                    if (!ui.load().isEmpty() || !service.load().isEmpty()) failures.add(fields[field] + ":" + String.valueOf(value));
                    else rejected++;
                    if (!raw.equals(prefs.getString("rules", ""))) throw new AssertionError("Load rewrote source data");
                }
            }
            // No partially trusted list after a malformed member, preserving existing fail-closed policy.
            JSONObject bad = valid(); bad.remove("package");
            prefs.edit().putString("rules", new JSONArray().put(valid()).put(bad).toString()).commit();
            if (!ui.load().isEmpty()) failures.add("partially accepted array"); else rejected++;

            // Malformed optional boolean flags must also fail closed.
            for (String opt : new String[]{"literal", "exact", "ignoreSpaces", "snooze24h"}) {
                for (Object value : new Object[]{JSONObject.NULL, "true", 1}) {
                    JSONObject item = valid().put(opt, value);
                    String raw = new JSONArray().put(item).toString();
                    if (!prefs.edit().putString("rules", raw).commit()) throw new AssertionError("Fixture write failed");
                    if (!ui.load().isEmpty() || !service.load().isEmpty()) failures.add(opt + ":" + String.valueOf(value));
                    else rejected++;
                }
            }

            // Existing saved rules (without ignoreSpaces, or with legacy ignoreSpaces true/false) always ignore spaces.
            for (Object legacyValue : new Object[]{null, Boolean.TRUE, Boolean.FALSE}) {
                JSONObject legacyExisting = valid().put("phrase", "무료 배송").put("exceptions", "직접 수령");
                if (legacyValue != null) legacyExisting.put("ignoreSpaces", legacyValue);
                prefs.edit().putString("rules", new JSONArray().put(legacyExisting).toString()).commit();
                List<Rule> legacyLoaded = service.load();
                if (legacyLoaded.size() != 1
                        || !RuleMatcher.matches(legacyLoaded, "com.example.scope", "무료배송 도착")
                        || RuleMatcher.matches(legacyLoaded, "com.example.scope", "무료배송 직접수령")) {
                    throw new AssertionError("Legacy rule did not always ignore spaces: " + legacyValue);
                }
            }

            // Re-seed malformed fixture so unreadable-backup check runs below.
            prefs.edit().putString("rules", new JSONArray().put(valid().put("ignoreSpaces", 1)).toString()).commit();

            List<Rule> expected = new ArrayList<>();
            expected.add(new Rule(1, "com.example.scope", "SYNTHETIC APP", "coupon", true));
            expected.add(new Rule(2, "", "모든 앱", "sale;done", true));
            expected.add(new Rule(3, "", "모든 앱", "disabled", false));
            expected.add(new Rule(4, "", "모든 앱", "event", true));
            expected.add(new Rule(5, "com.example.exact", "EXACT APP", "only this", true, false, true));
            expected.add(new Rule(6, "com.example.space", "SPACE APP", "무료 배송", true, false, false, null, false, "직접 수령"));
            // The last fixture is malformed: the UI must see that, and saving keeps the original.
            if (!ui.hasUnreadableRules()) throw new AssertionError("Unreadable rules not reported");
            String unreadable = prefs.getString("rules", "");
            prefs.edit().remove(BACKUP).commit();
            ui.save(expected);
            if (!unreadable.equals(prefs.getString(BACKUP, null)) || ui.hasUnreadableRules())
                throw new AssertionError("Unreadable rules overwritten without a preserved original");
            if (prefs.getString("rules", "").contains("ignoreSpaces"))
                throw new AssertionError("Saved rules should not serialize ignoreSpaces");
            List<Rule> loaded = service.load();
            if (loaded.size() != 6 || !loaded.get(0).packageName.equals("com.example.scope")
                    || !loaded.get(1).packageName.isEmpty() || loaded.get(2).enabled
                    || !loaded.get(4).exact)
                throw new AssertionError("Valid scope/toggle round trip");
            if (!RuleMatcher.matches(loaded, "com.example.scope", "COUPON")
                    || RuleMatcher.matches(loaded, "com.example.other", "coupon")
                    || !RuleMatcher.matches(loaded, "com.example.other", "sale done")
                    || !RuleMatcher.matches(loaded, "com.example.other", "event")
                    || RuleMatcher.matches(loaded, "com.example.other", "sale")
                    || RuleMatcher.matches(loaded, "com.example.other", "disabled")
                    || !RuleMatcher.matches(loaded, "com.example.exact", "only this")
                    || !RuleMatcher.matches(loaded, "com.example.exact", "onlythis")
                    || RuleMatcher.matches(loaded, "com.example.exact", "only this extra")
                    || !RuleMatcher.matches(loaded, "com.example.space", "무료배송 도착")
                    || RuleMatcher.matches(loaded, "com.example.space", "무료배송 직접수령"))
                throw new AssertionError("Valid matching regression");
            loaded.clear();
            if (service.load().size() != 6) throw new AssertionError("Cache defensive copy");
            expected.set(0, expected.get(0).withEnabled(false)); ui.save(expected);
            if (RuleMatcher.matches(service.load(), "com.example.scope", "coupon"))
                throw new AssertionError("Service cache ignored updated UI preferences");
            if (!failures.isEmpty()) throw new AssertionError("Unsafe persisted rules accepted: " + failures);
            return "PASS rule-store: per-rule migration, " + rejected + " malformed records rejected without rewriting preferences; valid save/load, scoped/global/disabled and semicolon AND matching, cross-instance cache refresh and defensive copies; unreadable original preserved on save\n";
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            if (hadSnooze) restore.putBoolean("snooze_24h", oldSnooze); else restore.remove("snooze_24h");
            if (oldFormat < 0) restore.remove("rules_format"); else restore.putInt("rules_format", oldFormat);
            if (hadBackup) restore.putString(BACKUP, backupBefore); else restore.remove(BACKUP);
            if (hadRules) restore.putString("rules", before); else restore.remove("rules");
            if (!restore.commit() || prefs.contains("rules") != hadRules
                    || (hadRules && !before.equals(prefs.getString("rules", ""))))
                throw new AssertionError("Isolated fixture restoration failed");
        }
    }
    private static JSONObject valid() throws Exception {
        return new JSONObject().put("id", 77).put("package", "com.example.scope")
                .put("app", "SYNTHETIC APP").put("phrase", "coupon").put("enabled", true);
    }
}
