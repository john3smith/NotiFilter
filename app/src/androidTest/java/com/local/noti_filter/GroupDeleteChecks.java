package com.local.noti_filter;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

final class GroupDeleteChecks {
    private static TextView find(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView)v).getText())) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView hit = find(group.getChildAt(i), text);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    static void run(Instrumentation test, MainActivity activity) throws Exception {
        RuleStore store = new RuleStore(test.getTargetContext());
        List<Rule> initial = store.load();
        String name = "긴 이름을 가진 테스트용 알림 앱입니다";
        List<Rule> sample = Arrays.asList(new Rule(1,"fixture.a",name,"첫째",true),
                new Rule(2,"fixture.a",name,"둘째",false), new Rule(3,"fixture.b","보존","셋째",true),
                new Rule(4,"","","넷째",true));
        Method render = MainActivity.class.getDeclaredMethod("render");
        render.setAccessible(true);
        try {
            store.save(sample);
            RuleUiInstrumentation.ui(test, () -> {
                try { render.invoke(activity); } catch (Exception e) { throw new RuntimeException(e); }
            });
            for (String action : new String[]{"취소","뒤로","삭제","모든 앱"}) {
                test.waitForIdleSync();
                boolean global = action.equals("모든 앱");
                RuleUiInstrumentation.ui(test, () -> {
                    View header = find(activity.getWindow().getDecorView(), global ? action : name);
                    while (!header.isLongClickable()) header = (View)header.getParent();
                    if (!header.performLongClick()) throw new AssertionError("Long press ignored");
                });
                test.waitForIdleSync();
                AlertDialog dialog = (AlertDialog)RuleUiInstrumentation.field(activity,"deleteRuleDialog");
                RuleUiInstrumentation.ui(test, () -> {
                    View root = dialog.getWindow().getDecorView();
                    TextView delete = find(root,"삭제"), cancel = find(root,"취소");
                    if (delete.getRight() >= cancel.getLeft() || cancel.getRight() > ((View)cancel.getParent()).getWidth())
                        throw new AssertionError("Button positions");
                    for (TextView b : new TextView[]{delete,cancel}) {
                        if (b.getLayout().getHeight() > b.getHeight()-b.getCompoundPaddingTop()-b.getCompoundPaddingBottom()
                                || b.getLayout().getEllipsisCount(0) != 0) throw new AssertionError("Clipped action");
                    }
                    if (action.equals("뒤로")) dialog.onBackPressed();
                    else (action.equals("취소") ? cancel : delete).performClick();
                });
                test.waitForIdleSync();
                List<Rule> expected = global ? sample.subList(2,3) : action.equals("삭제") ? sample.subList(2,4) : sample;
                if (!RuleStore.encode(store.load()).equals(RuleStore.encode(expected))) throw new AssertionError(action);
            }
        } finally { store.save(initial); }
    }
}