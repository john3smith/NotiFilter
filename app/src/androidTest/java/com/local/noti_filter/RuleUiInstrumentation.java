package com.local.noti_filter;

import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.ViewTreeObserver;
import android.widget.Button;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class RuleUiInstrumentation extends Instrumentation {
    private boolean safetyChecks;
    private boolean backupChecks;
    private boolean catalogChecks;
    private boolean groupDeleteChecks;
    private boolean sortChecks;
    private boolean historyChecks;
    private boolean historyLoadChecks;
    private boolean ruleStoreChecks;
    @Override public void onCreate(Bundle args) {
        groupDeleteChecks = args != null && "true".equals(args.getString("groupDeleteChecks"));
        safetyChecks = args != null && "true".equals(args.getString("safetyChecks"));
        backupChecks=args!=null && "true".equals(args.getString("backupChecks"));ruleStoreChecks=args!=null && "true".equals(args.getString("ruleStoreChecks"));historyLoadChecks=args!=null && "true".equals(args.getString("historyLoadChecks"));historyChecks=args!=null && "true".equals(args.getString("historyChecks"));catalogChecks=args!=null && "true".equals(args.getString("catalogChecks"));sortChecks=args!=null && "true".equals(args.getString("sortChecks"));super.onCreate(args);start(); }
    static Object field(Object owner,String name) throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    static void ui(Instrumentation test,Runnable action) {
        Throwable[] failure={null};test.runOnMainSync(()->{try{action.run();}catch(Throwable e){failure[0]=e;}});
        if(failure[0]!=null)throw new RuntimeException(failure[0]);
    }
    @Override public void onStart() {
        Bundle result=new Bundle();MainActivity screen=null;
        try {
            if(!getTargetContext().getPackageName().equals("com.local.noti_filter.uitest"))throw new IllegalStateException("Isolated clone only");
            if (backupChecks) {
                result.putString("stream", BackupChecks.run(getTargetContext()));
                finish(android.app.Activity.RESULT_OK, result);
                return;
            }
            if(ruleStoreChecks){result.putString("stream",RuleStoreChecks.run(getTargetContext()));finish(android.app.Activity.RESULT_OK,result);return;}
            if(historyLoadChecks){result.putString("stream",HistoryLoadChecks.run(this));finish(android.app.Activity.RESULT_OK,result);return;}
            if(historyChecks){
                String report=HistoryRetentionChecks.run(getTargetContext());
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(getTargetContext().getCacheDir(),"retention-result.txt"))) {
                    out.write(report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                result.putString("stream",report);finish(android.app.Activity.RESULT_OK,result);return;
            }
            screen=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity=screen;waitForIdleSync();ArrayList<Long> times=new ArrayList<>();
            if (safetyChecks) {
                SafetyChecks.run(this, activity);
                result.putString("stream","PASS options, preview, pause, save, search and recovery\n");
                finish(android.app.Activity.RESULT_OK,result);
                return;
            }
            if (groupDeleteChecks) {
                GroupDeleteChecks.run(this, activity);
                result.putString("stream","PASS group deletion and cancellation\n");
                finish(android.app.Activity.RESULT_OK,result);
                return;
            }
            if(sortChecks){RuleSortChecks.run(this,activity);result.putString("stream","PASS 8 sorting UI checks; clone rules and sort preference restored\n");finish(android.app.Activity.RESULT_OK,result);return;}
            if(catalogChecks){CatalogDialogChecks.run(this,activity);result.putString("stream","PASS async dialog/cache/edit/picker checks; clone rules restored\n");finish(android.app.Activity.RESULT_OK,result);return;}
            for(int i=0;i<4;i++) {
                CountDownLatch drawn=new CountDownLatch(1);long[] started={0},elapsed={0};
                ui(this,()->{
                    try {
                        started[0]=SystemClock.elapsedRealtimeNanos();
                        ((Button)field(activity,"addRuleButton")).performClick();
                        AlertDialog d=(AlertDialog)field(activity,"addRuleDialog");
                        d.getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
                            @Override public boolean onPreDraw(){d.getWindow().getDecorView().getViewTreeObserver().removeOnPreDrawListener(this);
                                elapsed[0]=(SystemClock.elapsedRealtimeNanos()-started[0])/1000000;drawn.countDown();return true;}
                        });
                    } catch(Exception e){throw new RuntimeException(e);}
                });
                if(!drawn.await(20,TimeUnit.SECONDS))throw new IllegalStateException("Dialog did not draw");
                times.add(elapsed[0]);
                ui(this,()->{try{((AlertDialog)field(activity,"addRuleDialog")).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();}catch(Exception e){throw new RuntimeException(e);}});
                waitForIdleSync();
            }
            result.putString("stream","PASS dialog click-to-first-draw ms="+times+" version="+getTargetContext().getPackageManager().getPackageInfo(getTargetContext().getPackageName(),0).versionName+"\n");
            finish(android.app.Activity.RESULT_OK,result);
        } catch(Throwable e){result.putString("stream","FAIL "+e+"\n");finish(android.app.Activity.RESULT_CANCELED,result);}
        finally {if(screen!=null){MainActivity done=screen;ui(this,done::finish);}}
    }
}
