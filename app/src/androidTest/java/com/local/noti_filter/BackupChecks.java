package com.local.noti_filter;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class BackupChecks {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static String run(Context app) throws Exception {
        List<Rule> rules = Arrays.asList(
                new Rule(3, "test.app", "테스트", "세미;콜론\n원문", false, true),
                new Rule(4, "", "모든 앱", "택배;발송", true),
                new Rule(5, "pkg", "앱", "", true, false, true, "example-key"),
                new Rule(6, "", "", "", true, false, true, null, true),
                new Rule(7, "", "", "배송", true, false, false, null, false, "긴급;VIP", true),
                new Rule(8, "pkg", "앱", "배송 완료", true, false, false, null, false, "직접 수령"));
        Rule scoped = new Rule(9, "pkg", "앱", "배송;도착", true, false, false, null, false, "예외",
                true, new RuleOptions(true));
        byte[] modern = RuleBackupFile.create(Collections.singletonList(scoped), "긴급;인증");
        Rule restoredScope = RuleBackupFile.parse(modern).get(0);
        String modernEncoded = RuleStore.encode(Collections.singletonList(scoped));
        check(!modernEncoded.contains("\"profile\"") && !modernEncoded.contains("\"start\"")
                && !modernEncoded.contains("\"end\""), "canonical omits removed options");
        check(restoredScope.options.any && RuleBackupFile.protection(modern).equals("긴급;인증"), "restore options");
        // Verify v1.0.51-v1.0.52 backups with profile/start/end still restore cleanly.
        org.json.JSONArray legacyScoped = new org.json.JSONArray(modernEncoded);
        legacyScoped.getJSONObject(0).put("profile", 2).put("start", 1320).put("end", 420);
        String legacyScopedJson = legacyScoped.toString();
        String legacyScopedDigest = android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                .digest((legacyScopedJson + "\n" + org.json.JSONObject.quote("긴급;인증"))
                        .getBytes(StandardCharsets.UTF_8)), android.util.Base64.NO_WRAP);
        byte[] legacyScopedBytes = new org.json.JSONObject().put("format", "NotiFilter.rules.2").put("saved", 1L)
                .put("rules", legacyScoped).put("protect", "긴급;인증").put("sha256", legacyScopedDigest)
                .toString().getBytes(StandardCharsets.UTF_8);
        List<Rule> restoredLegacyScoped = RuleBackupFile.parse(legacyScopedBytes);
        check(restoredLegacyScoped.size() == 1 && restoredLegacyScoped.get(0).options.any,
                "legacy schedule/profile backup restores cleanly");
        boolean rejected = false;
        try { RuleBackupFile.parse(new String(modern, StandardCharsets.UTF_8)
                .replace("긴급", "변조").getBytes(StandardCharsets.UTF_8)); }
        catch (Exception expected) { rejected = true; }
        check(rejected, "protection checksum");
        byte[] bytes = RuleBackupFile.create(rules);
        List<Rule> parsed = RuleBackupFile.parse(bytes);
        check(parsed.get(4).snooze24h && !parsed.get(5).snooze24h, "per-rule snooze");
        check("긴급;VIP".equals(parsed.get(4).exceptions), "exceptions preserved");
        check("직접 수령".equals(parsed.get(5).exceptions), "space rule exceptions preserved");
        check(!RuleStore.encode(rules).contains("ignoreSpaces"), "canonical backup omits ignoreSpaces");
        check(RuleStore.encode(rules).equals(RuleStore.encode(parsed)), "round trip");
        // Verify v1.0.43-v1.0.45 backup formats with explicit "ignoreSpaces":true or false still restore cleanly.
        for (boolean legacyFlag : new boolean[]{true, false}) {
            org.json.JSONArray legacy = new org.json.JSONArray(RuleStore.encode(Collections.singletonList(rules.get(5))));
            legacy.getJSONObject(0).put("ignoreSpaces", legacyFlag);
            String legacyJson = legacy.toString();
            String legacyDigest = android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(legacyJson.getBytes(StandardCharsets.UTF_8)), android.util.Base64.NO_WRAP);
            byte[] legacyBytes = new org.json.JSONObject().put("format", "NotiFilter.rules.1").put("saved", 1L)
                    .put("rules", legacy).put("sha256", legacyDigest).toString().getBytes(StandardCharsets.UTF_8);
            List<Rule> restored = RuleBackupFile.parse(legacyBytes);
            check(restored.size() == 1 && RuleMatcher.matches(restored, "pkg", "배송완료"),
                    "legacy ignoreSpaces=" + legacyFlag + " restore applies ignore spaces");
            check(!RuleMatcher.matches(restored, "pkg", "배송완료 직접수령"),
                    "legacy ignoreSpaces=" + legacyFlag + " restore applies ignore spaces to exceptions");
        }
        check(RuleBackupFile.parse(RuleBackupFile.create(Collections.emptyList())).isEmpty(), "empty");
        for (byte[] invalid : new byte[][] {
                Arrays.copyOf(bytes, bytes.length / 2),
                new String(bytes, StandardCharsets.UTF_8).replace("택배", "변조").getBytes(StandardCharsets.UTF_8),
                RuleBackupFile.create(Arrays.asList(rules.get(0), rules.get(0))) }) {
            boolean failed = false;
            try { RuleBackupFile.parse(invalid); } catch (Exception expected) { failed = true; }
            check(failed, "corrupted backup accepted");
        }
        SharedPreferences prefs = app.getSharedPreferences("backup_timing_test", Context.MODE_PRIVATE);
        try {
            check(prefs.edit().clear().commit(), "test state reset");
            RuleBackupJob.retainPrevious(prefs, new byte[0], modern);
            check(!prefs.contains(RuleStore.BACKUP), "empty backup");
            RuleBackupJob.retainPrevious(prefs, modern, bytes);
            RuleBackupJob.retainPrevious(prefs, bytes, bytes);
            check(RuleStore.parseStrict(prefs.getString(RuleStore.BACKUP, "[]")).get(0).options.any
                    && "긴급;인증".equals(prefs.getString(RuleStore.BACKUP + ".protect", null)),
                    "previous distinct backup retained");
            SharedPreferences.Editor edit = prefs.edit();
            RuleBackupJob.mark(edit, 1000);
            edit.apply();
            check(prefs.getLong(RuleBackupJob.DUE, 0) == 301000, "first deadline");
            edit = prefs.edit();
            RuleBackupJob.mark(edit, 300999);
            edit.apply();
            check(prefs.getLong(RuleBackupJob.DUE, 0) == 600999, "last change wins");
        } finally { prefs.edit().clear().commit(); }
        return "PASS backup round trip, empty, truncated, tampered, duplicate ID, first and revised deadlines";
    }
}
