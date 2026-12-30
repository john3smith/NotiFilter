package com.local.noti_filter;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SafetyChecks {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static boolean containsText(View view, String needle) {
        if (view == null) return false;
        if (view instanceof TextView) {
            CharSequence t = ((TextView) view).getText();
            if (t != null && t.toString().contains(needle)) return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (containsText(g.getChildAt(i), needle)) return true;
            }
        }
        return false;
    }

    private static void verifyButton(Button b) {
        check(b.getWidth() > 0 && b.isEnabled(), "missing button " + b.getText());
        check(b.getLayout().getHeight() <= b.getHeight() - b.getCompoundPaddingTop()
                - b.getCompoundPaddingBottom(), "height " + b.getText());
        check(b.getLeft() >= 0 && b.getRight() <= ((View)b.getParent()).getWidth(), "width " + b.getText());
        for (int i = 0; i < b.getLineCount(); i++)
            check(b.getLayout().getEllipsisCount(i) == 0, "truncated " + b.getText());
    }

    private static void verifyAction(Button action) {
        verifyButton(action);
        android.graphics.Rect visible = new android.graphics.Rect();
        check(action.getWidth() >= ModernDialog.dp(action.getContext(), 104)
                && action.getHeight() >= ModernDialog.dp(action.getContext(), 56)
                && action.isClickable(), "small action " + action.getText());
        check(action.getLocalVisibleRect(visible) && visible.width() == action.getWidth()
                && visible.height() == action.getHeight(), "clipped action " + action.getText()
                + " " + visible + " of " + action.getWidth() + "x" + action.getHeight());
    }

    private static void checkDialogActions(Instrumentation test, MainActivity screen) throws Exception {
        Button open = (Button)RuleUiInstrumentation.field(screen, "activeNotificationsButton");
        RuleUiInstrumentation.ui(test, open::performClick);
        test.waitForIdleSync();
        AlertDialog active = (AlertDialog)RuleUiInstrumentation.field(screen, "activeNotificationsDialog");
        Button refresh = active.getButton(AlertDialog.BUTTON_POSITIVE);
        long until = SystemClock.uptimeMillis() + 3000;
        while (!refresh.isEnabled() && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(30);
            test.waitForIdleSync();
        }
        RuleUiInstrumentation.ui(test, () -> {
            verifyAction(refresh);
            verifyAction(active.getButton(AlertDialog.BUTTON_NEGATIVE));
            refresh.performClick();
            check(active.isShowing() && !refresh.isEnabled(), "refresh did not start");
            active.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        });
        test.waitForIdleSync();
        check(!active.isShowing(), "close ignored");
        // Exercise a full message panel so stacked actions cannot borrow unused space.
        for (String label : new String[]{"확인", "문구 없이 저장"}) {
            AlertDialog[] current = new AlertDialog[1];
            boolean confirm = label.equals("확인");
            RuleUiInstrumentation.ui(test, () -> {
                AlertDialog.Builder builder = ModernDialog.builder(screen, "안내", null)
                        .setView(ModernDialog.messageBody(screen, String.join("\n", Collections.nCopies(60, "긴 문구"))))
                        .setPositiveButton(label, null);
                if (!confirm) builder.setNegativeButton("취소", null);
                current[0] = builder.create();
                ModernDialog.show(current[0], !confirm);
            });
            test.waitForIdleSync();
            RuleUiInstrumentation.ui(test, () -> {
                Button dismiss = current[0].getButton(confirm ? AlertDialog.BUTTON_POSITIVE : AlertDialog.BUTTON_NEGATIVE);
                if (!confirm) verifyAction(current[0].getButton(AlertDialog.BUTTON_POSITIVE));
                verifyAction(dismiss);
                dismiss.performClick();
            });
            test.waitForIdleSync();
            check(!current[0].isShowing(), "dismiss ignored");
        }
    }

    static void run(Instrumentation test, MainActivity screen) throws Exception {
        checkDialogActions(test, screen);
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
                View decor = editor.getWindow().getDecorView();
                check(!containsText(decor, "시간대 지정"), "schedule option still shown");
                check(!containsText(decor, "프로필 범위"), "profile scope still shown");
                check(!containsText(decor, "모든 프로필"), "profile radio still shown");
                check(!((CheckBox)editor.findViewById(R.id.rule_apply_once)).isChecked(), "paused default");
                EditText phrase = editor.findViewById(R.id.rule_phrase);
                check(phrase.getMinLines() == 6 && phrase.getMaxLines() == 6, "phrase 6 lines");
                check(phrase.isVerticalScrollBarEnabled() && !phrase.isScrollbarFadingEnabled(),
                        "phrase right scrollbar");
                StringBuilder many = new StringBuilder();
                for (int i = 1; i <= 14; i++) {
                    if (i > 1) many.append('\n');
                    many.append("줄").append(i).append(" 테스트 알림 포함 문구");
                }
                phrase.setText(many.toString());
                phrase.setSelection(0);
                phrase.scrollTo(0, 0);
            });
            test.waitForIdleSync();
            int[] dragScroll = {0};
            RuleUiInstrumentation.ui(test, () -> {
                EditText phrase = editor.findViewById(R.id.rule_phrase);
                check(phrase.canScrollVertically(1), "phrase should be scrollable");
                phrase.requestFocus();
                android.graphics.Rect visible = new android.graphics.Rect();
                check(phrase.getGlobalVisibleRect(visible) && visible.height() > 20, "phrase visible");
                View decor = editor.getWindow().getDecorView();
                float x = visible.left + visible.width() * 0.5f;
                float startY = visible.top + visible.height() * 0.8f;
                float endY = visible.top + visible.height() * 0.2f;
                long down = SystemClock.uptimeMillis();
                MotionEvent e0 = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, startY, 0);
                decor.dispatchTouchEvent(e0);
                e0.recycle();
                for (int step = 1; step <= 8; step++) {
                    float y = startY + (endY - startY) * (step / 8f);
                    MotionEvent em = MotionEvent.obtain(down, down + step * 16L, MotionEvent.ACTION_MOVE, x, y, 0);
                    decor.dispatchTouchEvent(em);
                    em.recycle();
                }
                MotionEvent e1 = MotionEvent.obtain(down, down + 150L, MotionEvent.ACTION_UP, x, endY, 0);
                decor.dispatchTouchEvent(e1);
                e1.recycle();
                dragScroll[0] = phrase.getScrollY();
                phrase.setText(fixture.phrase);
                editor.findViewById(R.id.rule_any).performClick();
            });
            test.waitForIdleSync();
            check(dragScroll[0] > 0, "phrase drag scroll did not move: " + dragScroll[0]);
            RuleUiInstrumentation.ui(test, () -> {
                Button save = editor.getButton(-1);
                check("저장".equals(save.getText().toString()), "positive label " + save.getText());
                verifyButton(save);
                verifyAction(editor.getButton(-2));
                save.performClick();
            });
            test.waitForIdleSync();
            check(RuleUiInstrumentation.field(screen, "reviewDialog") == null, "preview dialog opened on add");
            check(RuleUiInstrumentation.field(screen, "addRuleDialog") == null, "editor remained open on add");
            List<Rule> current = store.load();
            check(current.size() == before.size() + 1, "direct save count");
            Rule saved = current.get(current.size() - 1);
            check(store.isPaused() && saved.options.any && saved.phrase.equals(fixture.phrase), "save options");
            RuleUiInstrumentation.ui(test, () -> {
                try { show.invoke(screen, saved, null); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            test.waitForIdleSync();
            AlertDialog editDialog = (AlertDialog)RuleUiInstrumentation.field(screen, "addRuleDialog");
            RuleUiInstrumentation.ui(test, () -> {
                EditText phrase = editDialog.findViewById(R.id.rule_phrase);
                check(phrase.getMinLines() == 6 && phrase.getMaxLines() == 6, "edit phrase 6 lines");
                Button save = editDialog.getButton(-1);
                check("저장".equals(save.getText().toString()), "edit positive label " + save.getText());
                verifyButton(save);
                verifyButton(editDialog.getButton(-2));
                phrase.setText("배송;변경");
                save.performClick();
            });
            test.waitForIdleSync();
            check(RuleUiInstrumentation.field(screen, "reviewDialog") == null, "preview dialog opened on edit");
            check(RuleUiInstrumentation.field(screen, "addRuleDialog") == null, "editor remained open on edit");
            current = store.load();
            Rule updated = current.get(current.size() - 1);
            check(updated.id == saved.id && "배송;변경".equals(updated.phrase) && updated.enabled, "direct edit save");
            RuleUiInstrumentation.ui(test, () -> verifyButton(screen.findViewById(R.id.rule_search)));
            store.delete(before, Collections.singletonList(updated));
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
