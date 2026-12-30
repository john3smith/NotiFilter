package com.local.noti_filter;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.List;
import java.util.Date;
import java.text.DateFormat;
import static com.local.noti_filter.RuleBackupJob.*;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Local settings entry point; the existing disclosure remains before Android permission settings. */
public final class SettingsActivity extends Activity {
    private static final int BLUE = Color.rgb(37, 99, 235);
    private static final int INK = Color.rgb(28, 39, 58);
    private static final int MUTED = Color.rgb(97, 108, 126);
    private LinearLayout root;
    private AlertDialog settingsDialog;

    @Override public void onCreate(Bundle state) { super.onCreate(state); render(); }
    @Override protected void onResume() { super.onResume(); if (root != null) render(); }
    @Override protected void onDestroy() {
        if (settingsDialog != null) settingsDialog.dismiss();
        super.onDestroy();
    }
    private void showSettingsDialog(AlertDialog dialog) {
        if ((settingsDialog != null && settingsDialog.isShowing()) || isFinishing() || isDestroyed()) return;
        settingsDialog = dialog;
        dialog.setOnDismissListener(closed -> {
            if (settingsDialog == dialog) settingsDialog = null;
        });
        dialog.setOnShowListener(ignored -> ModernDialog.styleButtons(dialog, false));
        dialog.show();
        ModernDialog.applyChrome(dialog);
    }
    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }
    private GradientDrawable shape(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color); background.setCornerRadius(dp(16)); return background;
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }
    private Button button(String label) {
        Button view = new Button(this);
        view.setText(label); view.setAllCaps(false); view.setTextSize(14);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD); view.setTextColor(BLUE);
        view.setGravity(Gravity.CENTER); view.setSingleLine(false); view.setMaxLines(Integer.MAX_VALUE);
        view.setMinWidth(0); view.setMinimumWidth(0); view.setMinHeight(dp(48)); view.setMinimumHeight(dp(48));
        view.setPadding(dp(16), dp(12), dp(16), dp(12));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x222563EB), shape(Color.rgb(234, 241, 255)), null));
        view.setStateListAnimator(null); view.setElevation(0); view.setTranslationZ(0);
        return view;
    }
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18)); card.setBackground(shape(Color.WHITE));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.topMargin = dp(18);
        root.addView(card, params); return card;
    }
    private void render() {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(247, 249, 252)); scroll.setClipToPadding(true);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28)); scroll.addView(root); setContentView(scroll);
        AdaptiveRow heading = new AdaptiveRow(this, false);
        heading.addView(text("설정", 26, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button back = button("돌아가기"); back.setId(R.id.settings_back);
        back.setOnClickListener(view -> finish()); heading.addView(back, new LinearLayout.LayoutParams(-2, -2)); root.addView(heading);

        LinearLayout access = card(); boolean granted = hasAccess();
        access.addView(text(granted ? "●  알림 접근 허용됨" : "●  알림 접근 권한 필요", 17,
                granted ? Color.rgb(24, 137, 84) : Color.rgb(196, 107, 15), true));
        TextView info = text("알림 내용을 읽어야 문구를 검사할 수 있습니다. 처리 이력은 기기에만 저장합니다.", 13, MUTED, false);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(-1, -2); infoParams.topMargin = dp(8); access.addView(info, infoParams);
        Button permission = button("알림 접근 설정 열기"); permission.setId(R.id.settings_notification_access);
        LinearLayout.LayoutParams permissionParams = new LinearLayout.LayoutParams(-1, -2); permissionParams.topMargin = dp(14);
        access.addView(permission, permissionParams); permission.setOnClickListener(view -> showAccessDisclosure());

        RuleStore store = new RuleStore(this);
        LinearLayout safety = card();
        safety.addView(text("알림 보호", 17, INK, true));
        safety.addView(text("공통 예외 문구가 있으면 모든 규칙보다 먼저 알림을 남깁니다.", 14, MUTED, false));
        action(safety, store.protections().isEmpty() ? "공통 예외 문구 추가" : "공통 예외 문구 수정", () -> {
            android.widget.EditText input = new android.widget.EditText(this);
            ModernDialog.styleInput(this, input);
            input.setSingleLine(false);
            input.setMinLines(3);
            input.setHint("예: 인증번호;긴급;결제");
            input.setText(store.protections());
            ScrollView wrap = new ScrollView(this);
            wrap.setPadding(dp(20), dp(6), dp(20), dp(10));
            wrap.addView(input);
            showSettingsDialog(ModernDialog.builder(this, "공통 예외 문구", "세미콜론이나 줄바꿈으로 구분합니다. 비우면 해제됩니다.")
                    .setView(wrap).setNegativeButton("취소", null).setPositiveButton("저장", (d, w) -> {
                        store.protect(input.getText().toString().trim());
                        render();
                    }).create());
        });
        List<Rule> deleted = store.snapshot(RuleStore.DELETED);
        if (deleted != null) action(safety, "마지막 삭제 복구 · " + deleted.size() + "개", () ->
                confirm("삭제한 규칙 복구", "현재 규칙을 유지하고 마지막으로 삭제한 규칙을 다시 추가합니다.", "복구", () -> {
                    toast(store.undoDelete() ? "삭제한 규칙을 복구했습니다." : "규칙이 변경되어 복구할 수 없습니다.");
                    render();
                }));
        backupCard();

        LinearLayout look = card(); look.addView(text("배경 투명도", 17, INK, true));
        TextView lookInfo = text("메인 화면의 틀과 버튼 배경색만 투명해집니다. 글자와 아이콘은 그대로 표시됩니다.", 13, MUTED, false);
        LinearLayout.LayoutParams lookParams = new LinearLayout.LayoutParams(-1, -2); lookParams.topMargin = dp(8); look.addView(lookInfo, lookParams);
        transparencyControl(look, R.id.settings_frame_transparency, "틀 투명도",
                BackgroundPhoto.frameTransparency(this), value -> BackgroundPhoto.setFrameTransparency(this, value));
        transparencyControl(look, R.id.settings_button_transparency, "버튼 배경 투명도",
                BackgroundPhoto.buttonTransparency(this), value -> BackgroundPhoto.setButtonTransparency(this, value));

        LinearLayout privacy = card(); privacy.addView(text("개인정보와 권한", 17, INK, true));
        Button policy = button("개인정보·권한 안내"); policy.setId(R.id.settings_privacy);
        LinearLayout.LayoutParams policyParams = new LinearLayout.LayoutParams(-1, -2); policyParams.topMargin = dp(12);
        privacy.addView(policy, policyParams);
        policy.setOnClickListener(view -> StoreInfo.show(this, this::showSettingsDialog));
    }
    private static final int CREATE = 401, RESTORE = 402, NOTIFY = 403;
    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private TextView backupState;
    private boolean busy;
    private boolean notifyEnabled;
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (p, key) -> {
        if (key != null && key.startsWith("backup.")) updateStatus();
    };

    @Override protected void onStart() {
        super.onStart();
        prefs(this).registerOnSharedPreferenceChangeListener(changes);
    }

    @Override protected void onStop() {
        prefs(this).unregisterOnSharedPreferenceChangeListener(changes);
        super.onStop();
    }

    private void backupCard() {
        LinearLayout box = card();
        box.addView(text("규칙 백업", 17, INK, true));
        notifyEnabled = notificationsOn();
        backupState = text("", 14, BLUE, true);
        backupState.setPadding(0, dp(10), 0, dp(6));
        box.addView(backupState);
        updateStatus();
        box.addView(text("파일 선택창에서 Google Drive를 선택하세요. 처음에 한 번 저장하고, "
                + "이후 마지막 규칙 변경 5분 뒤 같은 파일을 갱신합니다. 절전 중에는 늦어질 수 있습니다."
                + "\n공통 예외와 규칙 문구, 앱 정보가 암호화되지 않은 파일로 저장됩니다. 비공개 폴더를 사용하세요. 처리 이력은 제외됩니다.",
                13, MUTED, false));
        boolean linked = prefs(this).contains(URI);
        action(box, linked ? "백업 파일 변경" : "Google Drive에 백업 설정", () -> pick(CREATE));
        if (linked) {
            action(box, "지금 백업", this::backupNow);
            if (!notifyEnabled) action(box, "백업 알림 설정", () -> startActivity(
                    new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }
        action(box, "파일에서 규칙 복원", () -> pick(RESTORE));
        localRestore(box, RuleStore.BACKUP, "이전 백업 복원");
        localRestore(box, RuleStore.PREVIOUS, "복원 전 상태로 돌아가기");
        if (prefs(this).contains(RuleStore.DELETED) || prefs(this).contains(RuleStore.BACKUP)
                || prefs(this).contains(RuleStore.PREVIOUS)) {
            action(box, "기기 내 복구 사본 삭제", () -> confirm("복구 사본 삭제",
                    "최근 삭제한 규칙과 이전 백업, 복원 전 사본을 삭제합니다. 현재 규칙과 연결한 백업 파일은 유지합니다.",
                    "삭제", () -> {
                        prefs(this).edit().remove(RuleStore.DELETED).remove(RuleStore.BACKUP)
                                .remove(RuleStore.BACKUP + ".protect").remove("backup.previous.time")
                                .remove(RuleStore.PREVIOUS).remove(RuleStore.PREVIOUS + ".protect").apply();
                        render();
                    }));
        }
        if (linked) action(box, "자동 백업 해제", () -> confirm("자동 백업을 해제할까요?",
                "예약을 취소합니다. 이미 저장된 파일은 삭제되지 않습니다.", "해제", () -> {
                    String old = prefs(this).getString(URI, null);
                    prefs(this).edit().remove(URI).remove(TARGET).remove(DUE).remove(LAST).remove(ERROR).apply();
                    schedule(getApplicationContext());
                    release(old);
                    render();
                }));
    }

    private boolean notificationsOn() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        android.app.NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && (channel == null || channel.getImportance() > 0);
    }

    private void updateStatus() {
        SharedPreferences p = prefs(this);
        if (!p.contains(URI)) { backupState.setText("자동 백업 꺼짐"); return; }
        DateFormat fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        long last = p.getLong(LAST, 0), due = p.getLong(DUE, 0);
        String status = p.getString(TARGET, "선택한 파일") + " · 자동 백업 켜짐";
        if (active()) status += "\n규칙 백업 중";
        else if (p.contains(ERROR)) status += "\n" + p.getString(ERROR, "");
        else if (due > 0) status += due <= System.currentTimeMillis() ? "\n백업 대기 중"
                : "\n예약 " + fmt.format(new Date(due)) + " 이후";
        if (last > 0) status += "\n마지막 파일 저장 " + fmt.format(new Date(last));
        if (!notifyEnabled) status += "\n백업 진행 알림이 꺼져 있습니다.";
        backupState.setText(status);
    }

    private void localRestore(LinearLayout box, String key, String title) {
        RuleStore store = new RuleStore(this);
        if (!prefs(this).contains(key)) return;
        action(box, title, () -> {
            List<Rule> copy = store.snapshot(key);
            if (copy == null) { toast("저장된 사본을 읽을 수 없습니다."); return; }
            String protection = prefs(this).getString(key + ".protect", null);
            String date = key.equals(RuleStore.BACKUP) ? DateFormat.getDateTimeInstance().format(
                    new Date(prefs(this).getLong("backup.previous.time", 0))) + " 교체 전 사본. " : "";
            confirm(title, date + "현재 규칙 전체를 " + copy.size() + "개로 교체합니다. "
                    + (protection == null ? "공통 예외는 유지됩니다." : "공통 예외도 복원됩니다.")
                    + " 자동 백업을 켰다면 파일도 갱신됩니다.", "복원", () -> {
                        store.restore(copy, protection);
                        toast("규칙을 복원했습니다.");
                        render();
                    });
        });
    }

    private void action(LinearLayout box, String label, Runnable run) {
        Button b = button(label);
        b.setOnClickListener(v -> {
            if (busy) toast("파일 확인 중입니다.");
            else run.run();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(10);
        box.addView(b, params);
    }

    private void confirm(String title, String body, String yes, Runnable run) {
        showSettingsDialog(ModernDialog.builder(this, title, null)
                .setView(ModernDialog.messageBody(this, body)).setNegativeButton("취소", null)
                .setPositiveButton(yes, (d, w) -> run.run()).create());
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void pick(int code) {
        Intent intent = new Intent(code == CREATE ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(code == CREATE ? "application/json" : "*/*");
        if (code == CREATE) intent.putExtra(Intent.EXTRA_TITLE, "NotiFilter-rules.json")
                .addFlags(ACCESS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, code); }
        catch (android.content.ActivityNotFoundException e) { toast("파일 선택 앱이 필요합니다."); }
    }

    private void backupNow() {
        if (active()) { toast("이미 백업 중입니다."); return; }
        prefs(this).edit().putLong(DUE, System.currentTimeMillis()).remove(ERROR).apply();
        schedule(getApplicationContext());
        toast("백업을 요청했습니다.");
    }

    private void release(String old) {
        if (old == null) return;
        IO.execute(() -> {
            try { getContentResolver().releasePersistableUriPermission(Uri.parse(old), ACCESS); }
            catch (SecurityException ignored) { }
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == NOTIFY) {
            render();
            if (prefs(this).contains(DUE)) schedule(getApplicationContext());
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if ((code != CREATE && code != RESTORE) || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) { toast("파일을 선택해 주세요."); return; }
        busy = true;
        IO.execute(() -> {
            try {
                if (code == CREATE) {
                    getContentResolver().takePersistableUriPermission(uri, ACCESS);
                    runOnUiThread(() -> connect(uri));
                } else {
                    byte[] dataBytes = RuleBackupFile.read(this, uri);
                    List<Rule> rules = RuleBackupFile.parse(dataBytes);
                    String protection = RuleBackupFile.protection(dataBytes);
                    runOnUiThread(() -> {
                        busy = false;
                        if (isFinishing() || isDestroyed()) return;
                        confirm("규칙을 복원할까요?", "현재 규칙 전체를 파일의 규칙 " + rules.size()
                                + "개로 교체합니다. "
                                + (protection == null ? "공통 예외는 유지됩니다." : "공통 예외도 복원됩니다.")
                                + (prefs(this).contains(URI) ? " 자동 백업 파일도 5분 후 갱신됩니다." : ""),
                                "복원", () -> {
                                    new RuleStore(this).restore(rules, protection);
                                    render();
                                    toast("규칙 " + rules.size() + "개를 복원했습니다.");
                                });
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    toast(code == CREATE ? "계속 쓸 수 있는 파일을 선택해 주세요."
                            : "백업 파일을 확인할 수 없습니다. 기존 규칙을 유지합니다.");
                });
            }
        });
    }

    private void connect(Uri uri) {
        busy = false;
        String old = prefs(this).getString(URI, null);
        if (isFinishing() || isDestroyed()) {
            if (!uri.toString().equals(old)) release(uri.toString());
            return;
        }
        String name = "com.google.android.apps.docs.storage".equals(uri.getAuthority())
                ? "Google Drive" : "선택한 저장소";
        prefs(this).edit().putString(URI, uri.toString()).putString(TARGET, name)
                .remove(LAST).remove(ERROR).putLong(DUE, System.currentTimeMillis()).apply();
        if (!uri.toString().equals(old)) release(old);
        render();
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
        } else schedule(getApplicationContext());
    }

    /** Labeled 0-100 % slider; each change is saved and the main screen reads it on return. */
    private void transparencyControl(LinearLayout parent, int id, String label, int value,
                                     java.util.function.IntConsumer save) {
        TextView title = text("", 15, INK, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2); titleParams.topMargin = dp(16);
        parent.addView(title, titleParams);
        SeekBar slider = new SeekBar(this); slider.setId(id); slider.setMax(100); slider.setProgress(value);
        // ProgressBar sizes from its drawables plus padding, so padding keeps the 48dp target.
        slider.setMinimumHeight(dp(48)); slider.setPadding(dp(16), dp(14), dp(16), dp(14));
        slider.setProgressTintList(ColorStateList.valueOf(BLUE)); slider.setThumbTintList(ColorStateList.valueOf(BLUE));
        Runnable describe = () -> {
            int current = slider.getProgress();
            title.setText(label + ": " + current + "%");
            slider.setContentDescription(label + " " + current + "퍼센트");
        };
        describe.run();
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                describe.run();
                if (fromUser) save.accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        parent.addView(slider, new LinearLayout.LayoutParams(-1, -2));
    }
    private boolean hasAccess() {
        String listeners = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (listeners == null) return false;
        ComponentName self = new ComponentName(this, FilterService.class);
        for (String part : listeners.split(":")) if (self.equals(ComponentName.unflattenFromString(part))) return true;
        return false;
    }
    private void showAccessDisclosure() {
        if (settingsDialog != null || isFinishing() || isDestroyed()) return;
        // Keep actions in the same bounded scroll area as the disclosure. The platform
        // three-button footer can exceed a short window when large text stacks it.
        LinearLayout content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), dp(20));
        TextView body = text("규칙 검사를 위해 알림의 앱·제목·본문을 읽고, 일치하는 알림을 한 번 지웁니다. 규칙별로 24시간 숨김을 켤 수 있습니다. 처리가 확인된 알림 내용은 기기 내부 이력에 최대 100개 저장하며 이력 화면에서 지울 수 있습니다. 개발자 서버로 전송하지 않습니다. 권한을 거부하면 자동 필터만 사용할 수 없으며 Android 설정에서 언제든 해제할 수 있습니다.", 15, ModernDialog.BODY, false);
        body.setLineSpacing(dp(4), 1f);
        content.addView(body, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this); scroll.addView(content);
        AlertDialog disclosure = ModernDialog.builder(this, "알림 접근 권한 사용 안내",
                "자동 알림 숨김을 위해 필요한 권한 안내입니다.")
                .setView(scroll).create();
        Button consent = button("동의하고 설정 열기"); consent.setId(android.R.id.button1);
        consent.setTextColor(Color.WHITE);
        consent.setBackground(ModernDialog.ripple(this, 0x33FFFFFF, BLUE, 12));
        Button privacy = button("개인정보 안내"); privacy.setId(android.R.id.button3);
        Button cancel = button("취소"); cancel.setId(android.R.id.button2);
        cancel.setTextColor(ModernDialog.BODY);
        cancel.setBackground(ModernDialog.ripple(this, 0x1A1E293B, ModernDialog.SURFACE_DISABLED, 12));
        for (Button action : new Button[] {consent, privacy, cancel}) {
            ModernDialog.sizeAction(action);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(10); content.addView(action, params);
        }
        cancel.setOnClickListener(view -> disclosure.dismiss());
        privacy.setOnClickListener(view -> {
            if (settingsDialog != disclosure || isFinishing() || isDestroyed()) return;
            disclosure.dismiss();
            StoreInfo.show(this, this::showSettingsDialog);
        });
        consent.setOnClickListener(view -> {
            if (settingsDialog != disclosure || isFinishing() || isDestroyed()) return;
            disclosure.dismiss();
            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }
            catch (android.content.ActivityNotFoundException unavailable) {
                Toast.makeText(this, "이 기기에서 알림 접근 설정을 열 수 없습니다.", Toast.LENGTH_SHORT).show();
            }
        });
        showSettingsDialog(disclosure);
    }
}
