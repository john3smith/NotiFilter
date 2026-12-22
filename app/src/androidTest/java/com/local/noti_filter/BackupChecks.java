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
                new Rule(7, "", "", "배송", true, false, false, null, false, "긴급;VIP"),
                new Rule(8, "pkg", "앱", "배송 완료", true, false, false, null, false, "직접 수령", true));
        byte[] bytes = RuleBackupFile.create(rules);
        List<Rule> parsed = RuleBackupFile.parse(bytes);
        check("긴급;VIP".equals(parsed.get(4).exceptions) && !parsed.get(4).ignoreSpaces, "exceptions");
        check(parsed.get(5).ignoreSpaces && "직접 수령".equals(parsed.get(5).exceptions), "ignoreSpaces");
        check(RuleStore.encode(rules).equals(RuleStore.encode(parsed)), "round trip");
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
            SharedPreferences.Editor edit = prefs.edit();
            RuleBackupJob.mark(edit, 1000);
            edit.apply();
            check(prefs.getLong(RuleBackupJob.DUE, 0) == 301000, "first deadline");
            edit = prefs.edit();
            RuleBackupJob.mark(edit, 300999);
            edit.apply();
            check(prefs.getLong(RuleBackupJob.DUE, 0) == 600999, "last change wins");
        } finally { prefs.edit().clear().apply(); }
        return "PASS backup round trip, empty, truncated, tampered, duplicate ID, first and revised deadlines";
    }
}
