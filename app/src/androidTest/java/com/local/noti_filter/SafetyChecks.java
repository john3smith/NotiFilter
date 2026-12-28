package com.local.noti_filter;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SafetyChecks {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void verifyButton(Button b) {
        check(b.getWidth() > 0 && b.isEnabled(), "missing button " + b.getText());
        check(b.getLayout().getHeight() <= b.getHeight() - b.getCompoundPaddingTop()
                - b.getCompoundPaddingBottom(), "height " + b.getText());
        check(b.getLeft() >= 0 && b.getRight() <= ((View)b.getParent()).getWidth(), "width " + b.getText());
        for (int i = 0; i < b.getLineCount(); i++)
            check(b.getLayout().getEllipsisCount(i) == 0, "truncated " + b.getText());
    }

    static void run(Instrumentation test, MainActivity screen) throws Exception {
        RuleStore store = new RuleStore(screen);
        List<Rule> before = store.load();
        SharedPreferences prefs = RuleBackupJob.prefs(screen);
        String deleted = prefs.getString(RuleStore.DELETED, null);
        String prior = prefs.getString(RuleStore.PREVIOUS, null);
        String protect = prefs.getString(RuleStore.PREVIOUS + ".protect", null);
        boolean paused = store.isPaused();
        try {
            store.setPaused(true);
            Rule fixture = new Rule(0, "fixture.example", "긴 이름을 가진 테스트 앱입니다", "배송;무료", true, true);
            FilterService.ActiveNotification item = new FilterService.ActiveNotification(fixture.packageName,
                    fixture.appName, fixture.phrase, "", 1, "key", true, false, false);
            Method show = MainActivity.class.getDeclaredMethod("showRuleDialog", Rule.class,
                    FilterService.ActiveNotification.class);
            show.setAccessible(true);
            RuleUiInstrumentation.ui(test, () -> {
                try { show.invoke(screen, fixture, item); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            test.waitForIdleSync();
            AlertDialog editor = (AlertDialog)RuleUiInstrumentation.field(screen,"addRuleDialog");
            RuleUiInstrumentation.ui(test, () -> {
                check(!((CheckBox)editor.findViewById(R.id.rule_apply_once)).isChecked(), "paused default");
                editor.findViewById(R.id.rule_any).performClick();
                editor.findViewById(R.id.rule_schedule).performClick();
            });
            test.waitForIdleSync();
            RuleUiInstrumentation.ui(test, () -> {
                verifyButton(editor.findViewById(R.id.rule_start));
                verifyButton(editor.findViewById(R.id.rule_end));
                verifyButton(editor.getButton(-1));
                editor.getButton(-1).performClick();
            });
            test.waitForIdleSync();
            AlertDialog preview = (AlertDialog)RuleUiInstrumentation.field(screen,"reviewDialog");
            for (int i = 0; i < 50 && !preview.getButton(-1).isEnabled(); i++) Thread.sleep(100);
            test.waitForIdleSync();
            check(store.load().size() == before.size(),"preview saved early");
            RuleUiInstrumentation.ui(test, () -> {
                verifyButton(preview.getButton(-1));
                verifyButton(preview.getButton(-2));
                preview.getButton(-1).performClick();
            });
            test.waitForIdleSync();
            List<Rule> current = store.load();
            Rule saved = current.get(current.size()-1);
            check(store.isPaused() && saved.options.any && saved.options.start == 1320
                    && saved.options.end == 420 && saved.phrase.equals(fixture.phrase), "save options");
            RuleUiInstrumentation.ui(test, () -> verifyButton(screen.findViewById(R.id.rule_search)));
            store.delete(before, Collections.singletonList(saved));
            check(store.undoDelete() && !store.undoDelete(), "undo duplicate");
            check(store.load().size() == current.size(), "undo size");
            store.restore(new ArrayList<>(), null);
            check(store.snapshot(RuleStore.PREVIOUS).size() == current.size(), "pre-restore snapshot");
        } finally {
            store.save(before);
            prefs.edit().putBoolean("paused", paused).putString(RuleStore.DELETED, deleted)
                    .putString(RuleStore.PREVIOUS, prior).putString(RuleStore.PREVIOUS + ".protect", protect).commit();
        }
    }
}
