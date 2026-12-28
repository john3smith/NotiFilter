package com.local.noti_filter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int INK = Color.rgb(28, 39, 58);
    private static final int MUTED = Color.rgb(97, 108, 126);
    private static final int BLUE = Color.rgb(37, 99, 235);
    private static final int BG = Color.rgb(247, 249, 252);
    private RuleStore store;
    private LinearLayout root;
    private Button addRuleButton;
    private Button activeNotificationsButton;
    private AlertDialog activeNotificationsDialog;
    private int activeNotificationsRequest;
    private final java.util.concurrent.ExecutorService notificationLoader =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private AlertDialog addRuleDialog;
    private AlertDialog appPickerDialog;
    private AlertDialog ruleHelpDialog;
    private AlertDialog deleteRuleDialog;
    private AppCatalog catalog;
    private AppAdapter pickerAdapter;
    private EditText pickerSearch;
    private TextView pickerStatus;
    private boolean appsLoading=true,appsFailed;
    private final java.util.Set<String> expandedApps = new java.util.HashSet<>();
    private static final int PICK_BACKGROUND = 41;
    private final java.util.concurrent.ExecutorService photoWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private ImageView backgroundImage;
    // Read on every render so values changed in Settings apply on return.
    private int frameTransparency = BackgroundPhoto.DEFAULT_FRAME_TRANSPARENCY;
    private int buttonTransparency = BackgroundPhoto.DEFAULT_BUTTON_TRANSPARENCY;
    private android.graphics.Bitmap backgroundBitmap;
    private long backgroundBitmapVersion = -1;
    private long backgroundLoadingVersion = -1;
    private int backgroundRequest;
    private String ruleQuery = "";
    private AlertDialog reviewDialog;
    private boolean destroying;
    // Edits in the background dialog stay staged until 저장; 취소 leaves everything unchanged.
    private AlertDialog backgroundDialog;
    private Runnable backgroundDialogRefresh;
    private BackgroundPhoto.Mode stagedMode;
    private boolean stagedRemove;
    private java.io.File stagedPhoto;
    private android.net.Uri preparingPhoto;
    private String photoError;
    private boolean photoPicking;
    private int photoRequest;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null && state.getStringArrayList("expandedApps") != null)
            expandedApps.addAll(state.getStringArrayList("expandedApps"));
        catalog=AppCatalog.get(this);
        catalog.refresh();
        store = new RuleStore(this);
        RuleBackupJob.recover(getApplicationContext());
        render();
        if (state != null && state.getBoolean("backgroundDialog")) showBackgroundDialog(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if(catalog!=null)catalog.refresh();
        if (root != null) render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList("expandedApps", new ArrayList<>(expandedApps));
        if (backgroundDialog != null) {
            state.putBoolean("backgroundDialog", true);
            state.putString("backgroundMode", stagedMode.key);
            state.putBoolean("backgroundRemove", stagedRemove);
            if (stagedPhoto != null) state.putString("backgroundStaged", stagedPhoto.getPath());
            if (preparingPhoto != null) state.putParcelable("backgroundPreparing", preparingPhoto);
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        // Keep staged files for a recreated activity; abandoned ones are swept on the next fresh open.
        destroying = true;
        if (reviewDialog != null) reviewDialog.dismiss();
        photoRequest++;
        backgroundRequest++;
        if (backgroundDialog != null) backgroundDialog.dismiss();
        photoWorker.shutdownNow();
        activeNotificationsRequest++;
        if (activeNotificationsDialog != null) activeNotificationsDialog.dismiss();
        notificationLoader.shutdownNow();
        if (deleteRuleDialog != null) deleteRuleDialog.dismiss();
        if (ruleHelpDialog != null) ruleHelpDialog.dismiss();
        if (appPickerDialog != null) appPickerDialog.dismiss();
        if (addRuleDialog != null) addRuleDialog.dismiss();
        addRuleButton = null;
        super.onDestroy();
    }

    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private int frameColor(int color) { return BackgroundPhoto.withTransparency(color, frameTransparency); }
    private int buttonColor(int color) { return BackgroundPhoto.withTransparency(color, buttonTransparency); }

    /** Translucent background with an opaque ripple mask so feedback stays visible at any alpha. */
    private RippleDrawable pressable(int ripple, int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape(color, radius), shape(Color.WHITE, radius));
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(shape(frameColor(Color.WHITE), 20));
        // An elevation shadow would show through a translucent frame as a dark tint.
        box.setElevation(frameTransparency == 0 ? dp(2) : 0);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.bottomMargin = dp(14);
        root.addView(box, p);
        return box;
    }

    private void render() {
        frameTransparency = BackgroundPhoto.frameTransparency(this);
        buttonTransparency = BackgroundPhoto.buttonTransparency(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        scroll.setClipToPadding(true);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroll.addView(root);
        // The photo stays fixed behind the scrolling content in its original colors;
        // only frame and button colors are translucent, and text stays clean without outlines.
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(BG);
        backgroundImage = new ImageView(this);
        backgroundImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        screen.addView(backgroundImage, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);
        applyBackground();

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = text("알림을 더 조용하게", 13, BLUE, true);
        titles.addView(eyebrow);
        TextView title = text("문구 알림 필터", 29, INK, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(5);
        titles.addView(title, tp);
        LinearLayout headerActions = new LinearLayout(this);
        LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        historyParams.rightMargin = dp(8);
        headerActions.addView(headerIcon(R.id.main_history, R.drawable.ic_history, "알림 처리 이력",
                v -> startActivity(new Intent(this, HistoryActivity.class))), historyParams);
        headerActions.addView(headerIcon(R.id.main_background, R.drawable.ic_photo, "배경 사진",
                v -> showBackgroundDialog(null)), new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams settingsParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        settingsParams.leftMargin = dp(8);
        headerActions.addView(headerIcon(R.id.main_settings, R.drawable.ic_settings, "설정",
                v -> startActivity(new Intent(this, SettingsActivity.class))), settingsParams);
        LinearLayout heading = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Narrow or large-font screens move the icons to their own row instead of
                // squeezing the title into a column beside them.
                int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                headerActions.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int titleWidth = (int) Math.ceil(Math.max(
                        android.text.Layout.getDesiredWidth(title.getText(), title.getPaint()),
                        android.text.Layout.getDesiredWidth(eyebrow.getText(), eyebrow.getPaint())));
                boolean stacked = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && titleWidth + dp(12) + headerActions.getMeasuredWidth() > available;
                setOrientation(stacked ? VERTICAL : HORIZONTAL);
                LayoutParams titleParams = (LayoutParams) titles.getLayoutParams();
                titleParams.width = stacked ? LayoutParams.MATCH_PARENT : 0;
                titleParams.weight = stacked ? 0 : 1;
                LayoutParams actionParams = (LayoutParams) headerActions.getLayoutParams();
                actionParams.gravity = stacked ? Gravity.END : Gravity.TOP;
                actionParams.leftMargin = stacked ? 0 : dp(12);
                actionParams.topMargin = stacked ? dp(10) : 0;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        heading.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(headerActions, new LinearLayout.LayoutParams(-2, -2));
        root.addView(heading);
        TextView subtitle = text("원하는 앱과 문구를 선택하면 일치하는 알림을 자동으로 숨깁니다.", 14, MUTED, false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(8); sp.bottomMargin = dp(12);
        root.addView(subtitle, sp);

        boolean granted = hasAccess();
        boolean connected = granted && FilterService.isConnected();
        // Granted in Settings is not the same as bound: the system can leave the listener
        // unbound after updates, so show that state separately and ask for a rebind.
        if (granted && !connected) {
            FilterService.requestReconnect(this);
            // Binding usually completes within seconds (e.g. right after an update); refresh then.
            scheduleConnectionRefresh(root, 0);
        }
        TextView accessStatus = text(connected ? "●  알림 접근 허용됨 · 필터 동작 중"
                        : granted ? "●  알림 접근은 허용됐지만 필터 연결 대기 중 · 눌러서 다시 연결"
                        : "●  알림 접근 권한 필요 · 설정에서 확인", 13,
                connected ? Color.rgb(24, 137, 84) : Color.rgb(196, 107, 15), true);
        accessStatus.setId(R.id.access_status);
        if (!connected) {
            accessStatus.setMinHeight(dp(48));
            accessStatus.setGravity(Gravity.CENTER_VERTICAL);
            accessStatus.setOnClickListener(v -> {
                if (hasAccess()) {
                    FilterService.requestReconnect(this);
                    Toast.makeText(this, "필터 다시 연결을 요청했습니다. 잠시 후 상태가 갱신됩니다.",
                            Toast.LENGTH_LONG).show();
                    v.postDelayed(() -> { if (!isFinishing() && !isDestroyed()) render(); }, 1500);
                } else {
                    startActivity(new Intent(this, SettingsActivity.class));
                }
            });
        }
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.bottomMargin = dp(18);
        root.addView(accessStatus, statusParams);
        if (store.hasUnreadableRules()) {
            TextView corrupt = text("저장된 규칙을 읽을 수 없어 현재 어떤 알림도 숨기지 않습니다. "
                    + "새 규칙을 저장하면 읽을 수 없던 원본은 앱 안에 따로 보존됩니다.", 13,
                    Color.rgb(193, 60, 60), true);
            corrupt.setId(R.id.rules_unreadable);
            LinearLayout.LayoutParams corruptParams = new LinearLayout.LayoutParams(-1, -2);
            corruptParams.bottomMargin = dp(18);
            root.addView(corrupt, corruptParams);
        }

        LinearLayout control = card();
        LinearLayout controlRow = new LinearLayout(this);
        controlRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView controlLabel = text("필터 일시정지", 17, INK, true);
        controlRow.addView(controlLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch paused = toggleSwitch();
        paused.setId(R.id.filter_paused);
        paused.setSaveEnabled(false);
        paused.setChecked(store.isPaused());
        controlRow.addView(paused);
        control.addView(controlRow);
        paused.setContentDescription("필터 일시정지");
        paused.setOnCheckedChangeListener((view, checked) -> {
            store.setPaused(checked);
            if (!checked) scanInBackground(FilterService::clearExistingForEnabledRules, this::showScanResult);
        });
        TextView header = text("차단 규칙", 20, INK, true);
        root.addView(header);
        LinearLayout ruleHeader = new AdaptiveRow(this);
        ruleHeader.setGravity(Gravity.CENTER_VERTICAL);
        Button add = screenButton("+ 규칙 추가", true);
        addRuleButton = add;
        add.setEnabled(addRuleDialog == null && activeNotificationsDialog == null);
        ruleHeader.addView(add, new LinearLayout.LayoutParams(0, -2, 1));
        Button active = screenButton("+ 현재 알림에서 규칙 추가", false);
        active.setId(R.id.active_notifications);
        activeNotificationsButton = active;
        active.setEnabled(activeNotificationsDialog == null && addRuleDialog == null);
        LinearLayout.LayoutParams activeParams = new LinearLayout.LayoutParams(0, -2, 2);
        activeParams.leftMargin = dp(8);
        ruleHeader.addView(active, activeParams);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(10);
        root.addView(ruleHeader, actionsParams);
        add.setOnClickListener(v -> showAddDialog());
        active.setOnClickListener(v -> showActiveNotifications());

        LinearLayout sortRow=new AdaptiveRow(this, true);
        LinearLayout sortPanel = new LinearLayout(this);
        sortPanel.setOrientation(LinearLayout.VERTICAL);
        sortPanel.setPadding(dp(12), dp(10), dp(12), dp(6));
        sortPanel.setBackground(shape(frameColor(Color.rgb(239, 242, 246)), 12));
        Button search = button(ruleQuery.isEmpty() ? "규칙 검색" : "검색 중 · " + ruleQuery, false);
        search.setId(R.id.rule_search);
        search.setOnClickListener(v -> searchRules());
        sortPanel.addView(search, new LinearLayout.LayoutParams(-1, -2));
        if (!ruleQuery.isEmpty()) {
            Button reset = button("검색 해제", false);
            reset.setOnClickListener(v -> { ruleQuery = ""; render(); });
            sortPanel.addView(reset, new LinearLayout.LayoutParams(-1, -2));
        }
        sortPanel.addView(text("목록 정렬", 12, MUTED, true));
        RuleOrder.Mode selectedOrder=store.sortOrder();
        int[] sortIds={R.id.sort_newest,R.id.sort_oldest,R.id.sort_name};
        for (RuleOrder.Mode mode : RuleOrder.Mode.values()) {
            Button choice=button(mode.label, mode==selectedOrder);
            choice.setTextSize(13);
            choice.setPadding(dp(8), dp(4), dp(8), dp(4));
            choice.setTextColor(mode==selectedOrder ? Color.WHITE : MUTED);
            choice.setBackground(pressable(0x22334455,
                    mode==selectedOrder ? buttonColor(INK) : Color.TRANSPARENT, 8));
            choice.setId(sortIds[mode.ordinal()]);
            choice.setSelected(mode==selectedOrder);
            choice.setContentDescription(mode.label + (mode==selectedOrder ? " 선택됨" : " 정렬"));
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1);
            sortRow.addView(choice,cp);
            choice.setOnClickListener(v -> {
                if (store.sortOrder()==mode) return;
                int position=scroll.getScrollY();
                store.setSortOrder(mode);
                render();
                ScrollView next=(ScrollView)root.getParent();
                next.post(() -> next.scrollTo(0,position));
            });
        }
        LinearLayout.LayoutParams sortParams=new LinearLayout.LayoutParams(-1,-2);
        sortParams.topMargin=dp(24);sortParams.bottomMargin=dp(16);
        LinearLayout.LayoutParams sortOptions = new LinearLayout.LayoutParams(-1, -2);
        sortOptions.topMargin = dp(6);
        sortPanel.addView(sortRow,sortOptions);
        root.addView(sortPanel,sortParams);

        List<Rule> rules = new ArrayList<>(RuleOrder.sorted(store.load(),selectedOrder));
        if (!ruleQuery.isEmpty()) rules.removeIf(rule -> !RulePreview.contains(rule, ruleQuery));
        if (rules.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(text(ruleQuery.isEmpty() ? "아직 규칙이 없습니다" : "검색 결과가 없습니다", 17, INK, true));
            TextView hint = text(ruleQuery.isEmpty() ? "‘규칙 추가’를 눌러 앱과 포함 문구를 지정해 주세요." : "검색어를 바꾸거나 검색을 해제해 주세요.", 14, MUTED, false);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
            hp.topMargin = dp(7);
            empty.addView(hint, hp);
        } else {
            java.util.Map<String, List<Rule>> groups = new java.util.LinkedHashMap<>();
            for (Rule rule : rules)
                groups.computeIfAbsent(rule.packageName, key -> new ArrayList<>()).add(rule);
            if (ruleQuery.isEmpty()) expandedApps.retainAll(groups.keySet());
            else expandedApps.addAll(groups.keySet());
            for (java.util.Map.Entry<String, List<Rule>> group : groups.entrySet()) {
                String key = group.getKey();
                List<Rule> members = group.getValue();
                Rule first = members.get(0);
                String name = key.isEmpty() ? "모든 앱" : first.appName.isEmpty() ? key : first.appName;
                LinearLayout groupBox = new LinearLayout(this);
                groupBox.setOrientation(LinearLayout.VERTICAL);
                groupBox.setBackground(shape(frameColor(Color.rgb(225, 235, 252)), 16));
                groupBox.setClipToOutline(true);
                groupBox.setElevation(0);
                LinearLayout.LayoutParams groupParams = new LinearLayout.LayoutParams(-1, -2);
                groupParams.bottomMargin = dp(12);
                root.addView(groupBox, groupParams);

                LinearLayout headerInfo = new LinearLayout(this);
                headerInfo.setGravity(Gravity.CENTER_VERTICAL);
                android.widget.ImageView icon = new android.widget.ImageView(this);
                android.graphics.drawable.Drawable appIcon = getPackageManager().getDefaultActivityIcon();
                if (!key.isEmpty()) {
                    try { appIcon = getPackageManager().getApplicationIcon(key); }
                    catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
                }
                icon.setImageDrawable(appIcon);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                headerInfo.addView(icon, new LinearLayout.LayoutParams(dp(32), dp(32)));
                LinearLayout groupTitle = new LinearLayout(this);
                groupTitle.setOrientation(LinearLayout.VERTICAL);
                groupTitle.setPadding(dp(10), 0, dp(8), 0);
                groupTitle.addView(text(name, 16, INK, true));
                groupTitle.addView(text("규칙 " + members.size() + "개", 12, MUTED, false));
                headerInfo.addView(groupTitle, new LinearLayout.LayoutParams(0, -2, 1));
                Button toggle = screenButton("", false);
                toggle.setTextSize(12);
                toggle.setPadding(dp(12), dp(8), dp(12), dp(8));
                LinearLayout groupHeader = new LinearLayout(this) {
                    @Override protected void onMeasure(int widthSpec, int heightSpec) {
                        int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                        toggle.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                        int minInfoWidth = dp(32) + dp(10) + dp(8) + dp(88);
                        boolean stacked = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                                && toggle.getMeasuredWidth() + dp(4) + minInfoWidth > available;
                        setOrientation(stacked ? VERTICAL : HORIZONTAL);
                        setGravity(stacked ? Gravity.START : Gravity.CENTER_VERTICAL);
                        LayoutParams infoParams = (LayoutParams) headerInfo.getLayoutParams();
                        infoParams.width = stacked ? LayoutParams.MATCH_PARENT : 0;
                        infoParams.weight = stacked ? 0 : 1;
                        LayoutParams toggleParams = (LayoutParams) toggle.getLayoutParams();
                        toggleParams.gravity = stacked ? Gravity.END : Gravity.CENTER_VERTICAL;
                        toggleParams.leftMargin = stacked ? 0 : dp(4);
                        toggleParams.topMargin = stacked ? dp(8) : 0;
                        super.onMeasure(widthSpec, heightSpec);
                    }
                };
                groupHeader.setPadding(dp(14), dp(10), dp(12), dp(10));
                groupHeader.addView(headerInfo, new LinearLayout.LayoutParams(0, -2, 1));
                groupHeader.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout contents = new LinearLayout(this);
                contents.setOrientation(LinearLayout.VERTICAL);
                Runnable updateGroup = () -> {
                    boolean open = expandedApps.contains(key);
                    toggle.setText(open ? "접기 ▴" : "펼치기 ▾");
                    toggle.setContentDescription(name + ", 규칙 " + members.size() + "개, " + (open ? "접기" : "펼치기"));
                    contents.setVisibility(open ? View.VISIBLE : View.GONE);
                };
                if (ruleQuery.isEmpty()) groupHeader.setOnLongClickListener(v -> {
                    showDeleteConfirmation("규칙 전체 삭제", "‘" + name + "’ 항목의 규칙 "
                            + members.size() + "개를 모두 삭제할까요?\n다른 항목의 규칙은 유지됩니다.", members);
                    return true;
                });
                groupBox.addView(groupHeader, new LinearLayout.LayoutParams(-1, -2));
                groupBox.addView(contents, new LinearLayout.LayoutParams(-1, -2));
                for (Rule rule : members) addRuleCard(rule, contents);
                updateGroup.run();
                toggle.setOnClickListener(v -> {
                    if (!expandedApps.remove(key)) expandedApps.add(key);
                    updateGroup.run();
                });
            }
        }

        TextView foot = text("기본은 한 번 지우기입니다. 규칙을 추가하거나 수정할 때 24시간 숨김을 켤 수 있습니다.",
                12, MUTED, false);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(8);
        root.addView(foot, fp);
    }

    private void applyBackground() {
        backgroundImage.setScaleType(BackgroundPhoto.mode(this).scaleType);
        if (!BackgroundPhoto.hasPhoto(this)) {
            backgroundBitmap = null;
            backgroundBitmapVersion = -1;
            showBackgroundBitmap();
            return;
        }
        long version = BackgroundPhoto.version(this);
        // Until a changed photo finishes decoding, keep showing the previous one.
        showBackgroundBitmap();
        if (backgroundBitmapVersion == version || backgroundLoadingVersion == version) return;
        backgroundLoadingVersion = version;
        final int request = ++backgroundRequest;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int width = metrics.widthPixels, height = metrics.heightPixels;
        android.content.Context app = getApplicationContext();
        try {
            photoWorker.execute(() -> {
                android.graphics.Bitmap bitmap = BackgroundPhoto.loadForDisplay(app, width, height);
                runOnUiThread(() -> {
                    if (isDestroyed() || request != backgroundRequest) return;
                    backgroundLoadingVersion = -1;
                    if (BackgroundPhoto.version(this) != version) {
                        applyBackground();
                        return;
                    }
                    backgroundBitmap = bitmap;
                    backgroundBitmapVersion = version;
                    if (bitmap == null)
                        Toast.makeText(this, "배경 사진을 읽지 못해 기본 배경을 표시합니다.", Toast.LENGTH_LONG).show();
                    showBackgroundBitmap();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            backgroundLoadingVersion = -1;
        }
    }

    private void showBackgroundBitmap() {
        backgroundImage.setImageBitmap(backgroundBitmap);
        int visibility = backgroundBitmap != null ? View.VISIBLE : View.GONE;
        backgroundImage.setVisibility(visibility);
    }

    private void showBackgroundDialog(Bundle restored) {
        if (backgroundDialog != null || isFinishing() || isDestroyed()) return;
        if (restored == null) {
            // No dialog references staged copies now, so leftovers are safe to remove.
            BackgroundPhoto.clearStaging(this);
            stagedMode = BackgroundPhoto.mode(this);
            stagedRemove = false;
            stagedPhoto = null;
            preparingPhoto = null;
        } else {
            stagedMode = BackgroundPhoto.Mode.fromKey(restored.getString("backgroundMode", ""));
            stagedRemove = restored.getBoolean("backgroundRemove");
            String path = restored.getString("backgroundStaged");
            java.io.File staged = path == null ? null : new java.io.File(path);
            stagedPhoto = BackgroundPhoto.isStaged(this, staged) ? staged : null;
            preparingPhoto = restored.getParcelable("backgroundPreparing");
        }
        photoError = null;
        photoPicking = false;

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), dp(12));
        TextView status = text("", 13, ModernDialog.BODY, false);
        status.setId(R.id.background_status);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(14), dp(12), dp(14), dp(12));
        status.setBackground(ModernDialog.outlined(this, ModernDialog.SURFACE_MUTED, ModernDialog.BORDER, 1f, 12));
        content.addView(status, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = new AdaptiveRow(this, true);
        Button pick = button("사진 선택", true);
        pick.setId(R.id.background_pick);
        actions.addView(pick, new LinearLayout.LayoutParams(0, -2, 1));
        Button remove = button("사진 삭제", false);
        remove.setId(R.id.background_remove);
        remove.setTextColor(ModernDialog.DANGER);
        remove.setBackground(ModernDialog.ripple(this, 0x22DC2626, ModernDialog.DANGER_SOFT, 12));
        actions.addView(remove, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(14);
        content.addView(actions, actionsParams);
        TextView modeLabel = ModernDialog.sectionLabel(this, "표시 방식");
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        labelParams.topMargin = dp(18);
        content.addView(modeLabel, labelParams);
        android.widget.RadioGroup modes = new android.widget.RadioGroup(this);
        int[] modeIds = {R.id.background_mode_fill, R.id.background_mode_crop, R.id.background_mode_fit};
        List<android.widget.RadioButton> modeButtons = new ArrayList<>();
        Runnable syncModes = () -> {
            for (android.widget.RadioButton option : modeButtons) ModernDialog.updateRadioOption(this, option);
        };
        for (BackgroundPhoto.Mode mode : BackgroundPhoto.Mode.values()) {
            android.widget.RadioButton option = new android.widget.RadioButton(this);
            option.setId(modeIds[mode.ordinal()]);
            option.setText(mode.label);
            option.setChecked(mode == stagedMode);
            ModernDialog.styleRadioOption(this, option);
            option.setOnCheckedChangeListener((view, checked) -> {
                if (checked) stagedMode = mode;
                syncModes.run();
            });
            android.widget.RadioGroup.LayoutParams rp = new android.widget.RadioGroup.LayoutParams(-1, -2);
            rp.topMargin = dp(8);
            modes.addView(option, rp);
            modeButtons.add(option);
        }
        LinearLayout.LayoutParams modesParams = new LinearLayout.LayoutParams(-1, -2);
        modesParams.topMargin = dp(2);
        content.addView(modes, modesParams);
        ScrollView formScroll = new ScrollView(this);
        formScroll.addView(content);
        AlertDialog dialog = ModernDialog.builder(this, "배경 사진", "메인 화면의 배경과 표시 방식을 설정합니다.")
                .setView(formScroll).setNegativeButton("취소", null)
                .setPositiveButton("저장", null).create();
        backgroundDialog = dialog;
        Runnable refresh = () -> {
            if (backgroundDialog != dialog) return;
            boolean current = BackgroundPhoto.hasPhoto(this);
            boolean photo = stagedPhoto != null || (current && !stagedRemove);
            boolean busy = photoPicking || preparingPhoto != null;
            status.setText(photoError != null ? photoError
                    : preparingPhoto != null ? "사진을 준비하는 중입니다…"
                    : photoPicking ? "사진을 선택해 주세요."
                    : stagedPhoto != null ? "새 사진이 준비되었습니다. 저장을 누르면 적용됩니다."
                    : stagedRemove && current ? "저장하면 사진을 삭제하고 기본 배경으로 되돌립니다."
                    : current ? "현재 배경 사진을 사용 중입니다."
                    : "배경 사진이 없습니다. 기본 배경을 사용 중입니다.");
            status.setTextColor(photoError != null ? ModernDialog.DANGER : ModernDialog.BODY);
            status.setBackground(ModernDialog.outlined(this,
                    photoError != null ? ModernDialog.DANGER_SOFT : ModernDialog.SURFACE_MUTED,
                    photoError != null ? Color.rgb(252, 165, 165) : ModernDialog.BORDER, 1f, 12));
            pick.setText(photo ? "사진 변경" : "사진 선택");
            pick.setEnabled(!busy);
            remove.setEnabled(!busy && photo);
            remove.setAlpha(remove.isEnabled() ? 1f : 0.45f);
            for (android.widget.RadioButton option : modeButtons) option.setEnabled(photo && !busy);
            syncModes.run();
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (save != null) save.setEnabled(!busy);
        };
        backgroundDialogRefresh = refresh;
        pick.setOnClickListener(v -> {
            if (backgroundDialog != dialog || photoPicking || preparingPhoto != null) return;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
            photoError = null;
            try {
                startActivityForResult(intent, PICK_BACKGROUND);
                photoPicking = true;
            } catch (android.content.ActivityNotFoundException missing) {
                photoError = "사진을 선택할 수 있는 앱이 없습니다.";
            }
            refresh.run();
        });
        remove.setOnClickListener(v -> {
            if (backgroundDialog != dialog || photoPicking || preparingPhoto != null) return;
            if (stagedPhoto != null) {
                //noinspection ResultOfMethodCallIgnored
                stagedPhoto.delete();
                stagedPhoto = null;
            }
            stagedRemove = true;
            photoError = null;
            refresh.run();
        });
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(ignored -> {
            if (backgroundDialog != dialog) return;
            backgroundDialog = null;
            backgroundDialogRefresh = null;
            photoRequest++;
            // An activity being recreated restores and keeps using the staged copy.
            if (!destroying && stagedPhoto != null) //noinspection ResultOfMethodCallIgnored
                stagedPhoto.delete();
            stagedPhoto = null;
            preparingPhoto = null;
            photoPicking = false;
            photoError = null;
        });
        dialog.setOnShowListener(ignored -> {
            ModernDialog.styleButtons(dialog, false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> saveBackground(dialog));
            refresh.run();
        });
        dialog.show();
        ModernDialog.applyChrome(dialog);
        if (preparingPhoto != null) startPhotoPrepare(preparingPhoto);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_BACKGROUND) return;
        photoPicking = false;
        if (backgroundDialog == null) return;
        android.net.Uri picked = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (picked != null) startPhotoPrepare(picked);
        else if (backgroundDialogRefresh != null) backgroundDialogRefresh.run();
    }

    private void startPhotoPrepare(android.net.Uri uri) {
        final int request = ++photoRequest;
        preparingPhoto = uri;
        photoError = null;
        if (backgroundDialogRefresh != null) backgroundDialogRefresh.run();
        android.content.Context app = getApplicationContext();
        Runnable task = () -> {
            java.io.File prepared = null;
            String error = null;
            try {
                prepared = BackgroundPhoto.prepare(app, uri);
            } catch (BackgroundPhoto.PhotoException failed) {
                error = failed.getMessage();
            } catch (java.io.IOException | RuntimeException failed) {
                error = "사진을 준비하지 못했습니다. 다시 선택해 주세요.";
            }
            final java.io.File result = prepared;
            final String message = error;
            runOnUiThread(() -> {
                // Results for a closed dialog, a newer pick or a destroyed activity are discarded.
                if (isDestroyed() || request != photoRequest || backgroundDialog == null) {
                    if (result != null) //noinspection ResultOfMethodCallIgnored
                        result.delete();
                    return;
                }
                preparingPhoto = null;
                if (result != null) {
                    if (stagedPhoto != null) //noinspection ResultOfMethodCallIgnored
                        stagedPhoto.delete();
                    stagedPhoto = result;
                    stagedRemove = false;
                } else {
                    photoError = message;
                }
                if (backgroundDialogRefresh != null) backgroundDialogRefresh.run();
            });
        };
        try {
            photoWorker.execute(task);
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            preparingPhoto = null;
        }
    }

    private void saveBackground(AlertDialog dialog) {
        if (backgroundDialog != dialog || !dialog.isShowing() || photoPicking || preparingPhoto != null) return;
        boolean replaced = stagedPhoto != null;
        boolean removed = !replaced && stagedRemove && BackgroundPhoto.hasPhoto(this);
        if (!BackgroundPhoto.commit(this, stagedPhoto, stagedRemove, stagedMode)) {
            photoError = "배경을 저장하지 못했습니다. 이전 배경을 유지합니다.";
            if (backgroundDialogRefresh != null) backgroundDialogRefresh.run();
            return;
        }
        stagedPhoto = null; // Now the committed photo, not a staged copy.
        dialog.dismiss();
        Toast.makeText(this, replaced ? "배경 사진을 적용했습니다" : removed ? "기본 배경으로 되돌렸습니다"
                : "배경 설정을 저장했습니다", Toast.LENGTH_SHORT).show();
        ScrollView scroll = (ScrollView) root.getParent();
        int position = scroll.getScrollY();
        render();
        ScrollView next = (ScrollView) root.getParent();
        next.post(() -> next.scrollTo(0, position));
    }

    private ImageButton headerIcon(int id, int icon, String description, View.OnClickListener onClick) {
        ImageButton action = new ImageButton(this);
        action.setId(id);
        action.setImageResource(icon);
        action.setContentDescription(description);
        action.setPadding(dp(12), dp(12), dp(12), dp(12));
        action.setBackground(pressable(0x222563EB, buttonColor(Color.rgb(234, 241, 255)), 12));
        action.setOnClickListener(onClick);
        return action;
    }

    /** Main-screen button whose background color follows the button transparency setting. */
    private Button screenButton(String label, boolean primary) {
        Button b = button(label, primary);
        b.setBackground(pressable(primary ? 0x33FFFFFF : 0x222563EB,
                buttonColor(primary ? BLUE : Color.rgb(234, 241, 255)), 12));
        return b;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(14);
        b.setSingleLine(false);
        b.setMaxLines(Integer.MAX_VALUE);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(primary ? Color.WHITE : BLUE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x33FFFFFF : 0x222563EB),
                shape(primary ? BLUE : Color.rgb(234, 241, 255), 12), null));
        // The platform Button's default raised shadow is clipped by tight action rows.
        b.setStateListAnimator(null);
        b.setElevation(0);
        b.setTranslationZ(0);
        return b;
    }

    private Switch toggleSwitch() {
        Switch toggle = new Switch(this);
        toggle.setMinWidth(dp(76));
        toggle.setMinimumWidth(dp(76));
        toggle.setMinHeight(dp(56));
        toggle.setMinimumHeight(dp(56));
        toggle.setPadding(dp(10), dp(10), dp(10), dp(10));
        toggle.setSwitchMinWidth(dp(56));
        GradientDrawable thumb = shape(Color.WHITE, 13);
        thumb.setSize(dp(26), dp(26));
        toggle.setThumbDrawable(thumb);
        GradientDrawable track = shape(Color.WHITE, 9);
        track.setSize(dp(56), dp(18));
        toggle.setTrackDrawable(track);
        int[][] states = {new int[]{android.R.attr.state_checked}, new int[]{}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{BLUE, Color.rgb(112, 122, 138)}));
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{Color.rgb(176, 202, 255), Color.rgb(196, 204, 218)}));
        return toggle;
    }

    private void addRuleCard(Rule rule, LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(frameColor(Color.rgb(198, 214, 244)));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        dividerParams.leftMargin = dp(14);
        dividerParams.rightMargin = dp(14);
        parent.addView(divider, dividerParams);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        // Rows sit directly on the group frame; only the frame itself carries a color.
        box.setBackground(null);
        box.setPadding(dp(14), dp(10), dp(10), dp(12));
        box.setTag(R.id.rule_card_id, rule.id);
        parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
        Runnable editRule = () -> {
            // A switch may have changed since this card was rendered.
            for (Rule current : store.load()) {
                if (current.id == rule.id) {
                    showRuleDialog(current);
                    return;
                }
            }
        };
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this);
        names.setId(R.id.rule_content);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setMinimumHeight(dp(56));
        names.setPadding(dp(4), dp(4), dp(4), dp(4));
        names.setGravity(Gravity.CENTER_VERTICAL);
        names.setBackground(pressable(0x222563EB, Color.TRANSPARENT, 8));
        names.setFocusable(true);
        String ruleSummary = rule.matchBlank ? blankRuleLabel(rule)
                : rule.exact ? "정확히 일치: " + rule.phrase : "포함 문구: " + rule.phrase;
        String exceptionInfo = rule.exceptions.isEmpty() ? "" : "\n예외: " + rule.exceptions;
        String actionInfo = rule.snooze24h ? " · " + getString(R.string.snooze_title) : "";
        names.setContentDescription("규칙 수정: " + rule.appName + " " + ruleSummary + actionInfo + exceptionInfo);
        names.setOnClickListener(v -> editRule.run());
        if (rule.exact) {
            TextView badge = ModernDialog.badge(this, "정확히 일치",
                    ModernDialog.SURFACE_TINT, ModernDialog.BLUE_DARK);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.bottomMargin = dp(4);
            names.addView(badge, bp);
        }
        TextView phrase = text(rule.exact && !rule.matchBlank ? rule.phrase : ruleSummary,
                15, INK, false);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.topMargin = dp(2);
        names.addView(phrase, pp);
        names.addView(text((rule.options.any ? "하나 이상 · " : "") + rule.options.summary()
                + " · 처리 " + store.count(rule.id) + "회", 13, MUTED, false));
        if (rule.snooze24h) names.addView(text(getString(R.string.snooze_title), 14, BLUE, true));
        if (!exceptionInfo.isEmpty()) names.addView(text(exceptionInfo.trim(), 14, MUTED, false));
        LinearLayout.LayoutParams namesParams = new LinearLayout.LayoutParams(0, -2, 1);
        namesParams.setMarginEnd(dp(8));
        row.addView(names, namesParams);
        Switch enabled = toggleSwitch();
        enabled.setId(R.id.rule_enabled);
        // Repeated view IDs must never restore another card's toggle during recreation.
        enabled.setSaveEnabled(false);
        enabled.setChecked(rule.enabled);
        enabled.setContentDescription(rule.appName + " " + ruleSummary + actionInfo + exceptionInfo + " 규칙 활성화");
        row.addView(enabled);
        box.addView(row);
        enabled.setOnCheckedChangeListener((v, value) -> {
            List<Rule> rules = store.load();
            for (int i = 0; i < rules.size(); i++) if (rules.get(i).id == rule.id) rules.set(i, rule.withEnabled(value));
            store.save(rules);
            if (value) {
                Rule enabledRule = rule.withEnabled(true);
                scanInBackground(() -> FilterService.clearExistingForNewRule(enabledRule), this::showScanResult);
            }
        });
        Button edit = button("수정", false);
        edit.setOnClickListener(v -> editRule.run());
        Button delete = button("삭제", false);
        delete.setTextColor(Color.rgb(193, 60, 60));
        for (Button action : new Button[]{edit, delete}) {
            action.setTextSize(12);
            action.setPadding(dp(14), dp(8), dp(14), dp(8));
            // Rows have no backing of their own, so the actions carry the button color.
            action.setBackground(pressable(0x222563EB, buttonColor(Color.rgb(234, 241, 255)), 8));
        }
        int actionGap = dp(8);
        LinearLayout actions = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                edit.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                delete.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                boolean stacked = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && edit.getMeasuredWidth() + actionGap + delete.getMeasuredWidth() > available;
                setOrientation(stacked ? VERTICAL : HORIZONTAL);
                setGravity(Gravity.END);
                LayoutParams deleteParams = (LayoutParams) delete.getLayoutParams();
                deleteParams.leftMargin = stacked ? 0 : actionGap;
                deleteParams.topMargin = stacked ? actionGap : 0;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        actions.setGravity(Gravity.END);
        actions.addView(edit, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(-2, -2);
        deleteParams.leftMargin = actionGap;
        actions.addView(delete, deleteParams);
        LinearLayout.LayoutParams actionsBoxParams = new LinearLayout.LayoutParams(-1, -2);
        actionsBoxParams.topMargin = dp(6);
        box.addView(actions, actionsBoxParams);
        delete.setOnClickListener(v -> showDeleteRuleDialog(rule));
    }

    private void showDeleteRuleDialog(Rule rule) {
        if (deleteRuleDialog != null || isFinishing() || isDestroyed()) return;
        String appLabel = rule.packageName.isEmpty() ? "모든 앱" : (rule.appName.isEmpty() ? rule.packageName : rule.appName);
        String summary = rule.matchBlank ? blankRuleLabel(rule)
                : rule.exact ? "정확히 일치: " + rule.phrase : "포함 문구: " + rule.phrase;
        if (!rule.exceptions.isEmpty()) summary += "\n예외: " + rule.exceptions;
        showDeleteConfirmation("규칙 삭제", "이 규칙을 삭제할까요?\n\n대상 앱: " + appLabel
                + "\n조건: " + summary, java.util.Collections.singletonList(rule));
    }

    private void showDeleteConfirmation(String title, String message, List<Rule> targets) {
        if (deleteRuleDialog != null || isFinishing() || isDestroyed()) return;
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = ModernDialog.header(this, title, null);
        body.setPadding(dp(20), dp(22), dp(20), dp(20));
        scroll.addView(body);
        TextView detail = text(message, 15, INK, false);
        detail.setLineSpacing(dp(3), 1f);
        detail.setPadding(0, dp(12), 0, dp(8));
        body.addView(detail);
        body.addView(text("설정에서 마지막으로 삭제한 규칙 묶음을 복구할 수 있습니다.", 13, 0xFFB91C1C, true));

        LinearLayout actions = new LinearLayout(this);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        actions.setPadding(0, dp(22), 0, 0);
        Button delete = button("삭제", true);
        delete.setBackground(ModernDialog.ripple(this, 0x33FFFFFF, 0xFFE00020, 12));
        Button cancel = button("취소", false);
        cancel.setTextColor(INK);
        cancel.setBackground(ModernDialog.outlinedRipple(this, 0x182563EB, Color.WHITE, 0xFFBAC9DF, 1, 12));
        for (Button action : new Button[]{delete, cancel}) {
            action.setPadding(dp(6), dp(12), dp(6), dp(12));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (action == cancel) params.leftMargin = dp(16);
            actions.addView(action, params);
        }
        body.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog confirmation = new AlertDialog.Builder(this).setView(scroll).create();
        cancel.setOnClickListener(v -> confirmation.dismiss());
        delete.setOnClickListener(v -> {
            if (deleteRuleDialog != confirmation || isFinishing() || isDestroyed()) return;
            confirmation.dismiss();
            List<Rule> rules = store.load();
            java.util.Set<Long> ids = new java.util.HashSet<>();
            for (Rule target : targets) ids.add(target.id);
            String key = targets.get(0).packageName;
            int before = rules.size();
            rules.removeIf(item -> key.equals(item.packageName) && ids.contains(item.id));
            if (before - rules.size() == targets.size()) store.delete(rules, targets);
            else Toast.makeText(this, "규칙이 변경되었습니다. 다시 확인해 주세요.", Toast.LENGTH_SHORT).show();
            render();
        });
        deleteRuleDialog = confirmation;
        confirmation.setCanceledOnTouchOutside(false);
        confirmation.setOnDismissListener(dialog -> {
            if (deleteRuleDialog == confirmation) deleteRuleDialog = null;
        });
        ModernDialog.show(confirmation, true);
        cancel.requestFocus();
    }

    private void searchRules() {
        EditText input = new EditText(this);
        ModernDialog.styleInput(this, input);
        input.setSingleLine(true);
        input.setHint("앱 이름, 문구, 예외");
        input.setText(ruleQuery);
        input.setSelection(input.length());
        ScrollView box = new ScrollView(this);
        box.setPadding(dp(18), dp(6), dp(18), dp(10));
        box.addView(input);
        reviewDialog = ModernDialog.builder(this, "규칙 검색", null).setView(box)
                .setPositiveButton("검색", (d, w) -> {
                    ruleQuery = input.getText().toString().trim();
                    render();
                    root.post(() -> {
                        View search = findViewById(R.id.rule_search);
                        if (search != null) ((ScrollView)root.getParent()).scrollTo(0, ((View)search.getParent()).getTop());
                    });
                }).setNegativeButton("취소", null).create();
        ModernDialog.show(reviewDialog, false);
    }

    private CheckBox option(LinearLayout panel, int id, String name, String hint, boolean checked) {
        CheckBox check = new CheckBox(this);
        check.setId(id);
        check.setChecked(checked);
        LinearLayout card = ModernDialog.optionCard(this, check, name, hint);
        check.setOnCheckedChangeListener((btn, on) -> ModernDialog.updateOptionCard(this, card, check));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        panel.addView(card, params);
        return check;
    }

    private Button timeButton(LinearLayout times, String label, int[] minutes, int index, int id) {
        Button b = button(label + " " + RuleOptions.clock(minutes[index]), false);
        b.setId(id);
        b.setOnClickListener(v -> new android.app.TimePickerDialog(this, (picker, hour, minute) -> {
            minutes[index] = hour * 60 + minute;
            b.setText(getString(R.string.rule_time_label, label, RuleOptions.clock(minutes[index])));
        }, minutes[index] / 60, minutes[index] % 60, true).show());
        times.addView(b, new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    private void showAddDialog() {
        showRuleDialog(null);
    }

    private void showRuleDialog(Rule original) {
        showRuleDialog(original, null);
    }

    private void showRuleDialog(Rule original, FilterService.ActiveNotification source) {
        boolean fromNotification = source != null;
        // Add and edit share one dialog owner, including rapid repeated taps.
        if (addRuleDialog != null || activeNotificationsDialog != null || isFinishing() || isDestroyed()) return;
        final boolean prefilled = original != null;
        final boolean editing = prefilled && !fromNotification;
        final boolean initialLiteral = fromNotification || (prefilled && original.literal);
        final boolean initialExact = prefilled && original.exact;
        List<AppOption> apps = installedApps();
        final AppOption[] selected = {apps.get(0)};
        final boolean[] blankConfirmed = {false};
        if (prefilled && !original.packageName.isEmpty()) {
            // Retain the scope even if the app was uninstalled or has no launcher.
            selected[0] = new AppOption(original.packageName,
                    original.appName.isEmpty() ? original.packageName : original.appName,
                    getDrawable(R.drawable.app_icon));
            for (AppOption option : apps) {
                if (option.packageName.equals(original.packageName)) {
                    selected[0] = option;
                    break;
                }
            }
        }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), dp(12));

        content.addView(ModernDialog.sectionLabel(this, "대상 앱"), new LinearLayout.LayoutParams(-1, -2));
        Button choose = new Button(this);
        choose.setId(R.id.rule_choose_app);
        choose.setText("대상 앱: " + selected[0].label + "  ▾");
        ModernDialog.styleSelectorButton(this, choose);
        LinearLayout.LayoutParams chooseParams = new LinearLayout.LayoutParams(-1, -2);
        chooseParams.topMargin = dp(8);
        content.addView(choose, chooseParams);

        TextView loading = text("앱 목록 확인 중…", 12, ModernDialog.MUTED, false);
        LinearLayout.LayoutParams loadParams = new LinearLayout.LayoutParams(-1, -2);
        loadParams.topMargin = dp(6);
        content.addView(loading, loadParams);
        choose.setOnClickListener(v -> showAppPicker(apps, option -> {
            selected[0] = option;
            choose.setText("대상 앱: " + option.label + "  ▾");
        }));

        LinearLayout phraseHeader = new LinearLayout(this);
        phraseHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView phraseLabel = ModernDialog.sectionLabel(this, "");
        phraseHeader.addView(phraseLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView help = text("?", 16, ModernDialog.BLUE_DARK, true);
        help.setGravity(Gravity.CENTER);
        help.setMinWidth(dp(36));
        help.setMinHeight(dp(36));
        help.setBackground(ModernDialog.ripple(this, 0x222563EB, ModernDialog.SURFACE_TINT, 18));
        help.setContentDescription("문구 조건 도움말");
        phraseHeader.addView(help, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = dp(16);
        content.addView(phraseHeader, hp);

        EditText phrase = new EditText(this);
        phrase.setId(R.id.rule_phrase);
        ModernDialog.styleInput(this, phrase);
        phrase.setMinHeight(dp(54));
        if (prefilled) {
            phrase.setText(original.phrase);
            phrase.setSelection(phrase.length());
        }
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, -2);
        ep.topMargin = dp(8);
        content.addView(phrase, ep);
        TextView blankHelp = text(prefilled && original.notificationKey != null
                        ? "문구를 비워 두면 문구 없는 동일 알림 규칙을 유지합니다."
                        : "문구를 비워 두면 대상 앱의 문구 없는 알림만 제거합니다.",
                12, ModernDialog.MUTED, false);
        LinearLayout.LayoutParams blankHelpParams = new LinearLayout.LayoutParams(-1, -2);
        blankHelpParams.topMargin = dp(6);
        content.addView(blankHelp, blankHelpParams);

        TextView exceptionsLabel = ModernDialog.sectionLabel(this, "예외 문구 (선택)");
        exceptionsLabel.setLabelFor(R.id.rule_exceptions);
        LinearLayout.LayoutParams exceptionParams = new LinearLayout.LayoutParams(-1, -2);
        exceptionParams.topMargin = dp(16);
        content.addView(exceptionsLabel, exceptionParams);
        EditText exceptions = new EditText(this);
        exceptions.setId(R.id.rule_exceptions);
        ModernDialog.styleInput(this, exceptions);
        exceptions.setSingleLine(false);
        exceptions.setMinHeight(dp(54));
        exceptions.setHint("예: 긴급;인증번호");
        if (prefilled) exceptions.setText(original.exceptions);
        content.addView(exceptions, new LinearLayout.LayoutParams(ep));
        content.addView(text("세미콜론(;)이나 줄바꿈으로 구분하세요. 하나라도 포함되면 이 규칙으로는 알림을 숨기지 않습니다.",
                12, ModernDialog.MUTED, false), new LinearLayout.LayoutParams(blankHelpParams));

        TextView optionsLabel = ModernDialog.sectionLabel(this, "규칙 옵션");
        LinearLayout.LayoutParams opLabelParams = new LinearLayout.LayoutParams(-1, -2);
        opLabelParams.topMargin = dp(16);
        content.addView(optionsLabel, opLabelParams);

        CheckBox exactCheck = new CheckBox(this);
        exactCheck.setId(R.id.rule_exact);
        exactCheck.setChecked(initialExact);
        LinearLayout exactCard = ModernDialog.optionCard(this, exactCheck,
                "정확히 같은 알람만 제거",
                "알림 전체 내용이 입력한 문구와 정확히 일치할 때만 제거합니다.");
        LinearLayout.LayoutParams exactParams = new LinearLayout.LayoutParams(-1, -2);
        exactParams.topMargin = dp(8);
        content.addView(exactCard, exactParams);

        CheckBox snoozeCheck = new CheckBox(this);
        snoozeCheck.setId(R.id.rule_snooze);
        snoozeCheck.setChecked(editing && original.snooze24h);
        LinearLayout snoozeCard = ModernDialog.optionCard(this, snoozeCheck,
                getString(R.string.snooze_title), getString(R.string.snooze_help));
        snoozeCheck.setOnCheckedChangeListener((button, checked) ->
                ModernDialog.updateOptionCard(this, snoozeCard, snoozeCheck));
        content.addView(snoozeCard, new LinearLayout.LayoutParams(exactParams));

        RuleOptions initial = editing ? original.options : RuleOptions.DEFAULT;
        CheckBox any = option(content, R.id.rule_any, "하나 이상 포함 (OR)",
                "세미콜론으로 나눈 문구 중 하나만 있어도 적용합니다. 끄면 모두 있어야 합니다.", initial.any);
        CheckBox schedule = option(content, R.id.rule_schedule, "시간대 지정",
                "매일 기기 시간 기준으로 시작부터 종료 직전까지 검사합니다.", initial.start >= 0);
        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.VERTICAL);
        int[] minutes = {initial.start < 0 ? 1320 : initial.start, initial.end < 0 ? 420 : initial.end};
        timeButton(times, "시작", minutes, 0, R.id.rule_start);
        timeButton(times, "종료", minutes, 1, R.id.rule_end);
        times.setVisibility(schedule.isChecked() ? View.VISIBLE : View.GONE);
        schedule.setOnCheckedChangeListener((v, on) -> {
            ModernDialog.updateOptionCard(this, (LinearLayout)schedule.getParent(), schedule);
            times.setVisibility(on ? View.VISIBLE : View.GONE);
        });
        content.addView(times);
        content.addView(ModernDialog.sectionLabel(this, "프로필 범위"));
        android.widget.RadioGroup profiles = new android.widget.RadioGroup(this);
        int[] scopeIds = {View.generateViewId(), View.generateViewId(), View.generateViewId()};
        String[] labels = {"모든 프로필", "이 프로필만", "다른 프로필만"};
        for (int i = 0; i < labels.length; i++) {
            android.widget.RadioButton radio = new android.widget.RadioButton(this);
            radio.setId(scopeIds[i]);
            radio.setText(labels[i]);
            radio.setTextColor(INK);
            radio.setSingleLine(false);
            radio.setMinHeight(dp(48));
            profiles.addView(radio, new android.widget.RadioGroup.LayoutParams(-1, -2));
        }
        profiles.check(scopeIds[initial.profile]);
        content.addView(profiles);
        content.addView(text("다른 프로필은 Android가 전달한 업무·보안폴더 등의 알림을 함께 뜻합니다.", 13, MUTED, false));
        CheckBox applyOnce = fromNotification && store.isPaused()
                ? option(content, R.id.rule_apply_once, "지금 한 번 적용", "일시정지를 유지하며 이 규칙에 맞는 현재 알림을 처리합니다.", false)
                : null;
        if (source != null) {
            if (!source.clearable) content.addView(text("고정 알림은 한 번 지우기로 처리할 수 없습니다.", 14, INK, true));
            if (source.publicRow) content.addView(text("내용 숨김 표시는 원문이 있을 때 포함 조건으로만 검사합니다.", 14, INK, true));
        }
        Runnable syncForm = () -> {
            boolean exactMode = exactCheck.isChecked();
            ((View)any.getParent()).setVisibility(exactMode ? View.GONE : View.VISIBLE);
            if (exactMode) {
                phrase.setSingleLine(false);
                phrase.setMaxLines(4);
                phrase.setHint(prefilled && original.matchBlank ? blankRuleLabel(original)
                        : "예: 정확히 일치할 알림 전체 문구");
                phraseLabel.setText("일치 문구 · 알림 전체 내용과 정확히 비교");
            } else if (initialLiteral) {
                phrase.setSingleLine(false);
                phrase.setMaxLines(4);
                phrase.setHint("알림 문구 그대로 입력");
                phraseLabel.setText("포함 문구 · 수정 시 세미콜론으로 구분");
            } else {
                phrase.setSingleLine(true);
                phrase.setHint("예: 택배;배송");
                phraseLabel.setText("포함 문구 · 세미콜론으로 구분");
            }
            ModernDialog.updateOptionCard(this, exactCard, exactCheck);
        };
        exactCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            phrase.setError(null);
            syncForm.run();
        });
        help.setOnClickListener(v -> showRuleHelp());
        syncForm.run();

        ScrollView formScroll = new ScrollView(this);
        formScroll.addView(content);
        AlertDialog dialog = ModernDialog.builder(this,
                        prefilled ? "차단 규칙 수정" : "차단 규칙 추가",
                        "선택한 앱에서 조건에 맞는 알림을 자동으로 숨깁니다.")
                .setView(formScroll).setNegativeButton("취소", null)
                .setPositiveButton(editing && !original.enabled ? "저장" : "미리보기", null).create();
        addRuleDialog = dialog;
        AppCatalog.Listener listener=(available,busy,failed)->{
            if(addRuleDialog!=dialog || !dialog.isShowing() || isDestroyed())return;
            apps.clear();apps.add(new AppOption("","모든 앱",getDrawable(R.drawable.app_icon)));
            for(AppCatalog.App app:available)apps.add(new AppOption(app.packageName,app.label,null));
            for(AppOption app:apps)if(app.packageName.equals(selected[0].packageName)){selected[0]=app;break;}
            choose.setText("대상 앱: "+selected[0].label+"  ▾");
            appsLoading=busy;appsFailed=failed;
            loading.setText(busy?"앱 목록 확인 중…":failed?"목록을 새로 읽지 못했습니다. 대상 앱 선택에서 다시 시도하세요.":"");
            loading.setVisibility(busy||failed?View.VISIBLE:View.GONE);
            if(pickerAdapter!=null)pickerAdapter.filter(pickerSearch.getText().toString());
            updatePickerStatus();
        };
        if (addRuleButton != null) addRuleButton.setEnabled(false);
        if (activeNotificationsButton != null) activeNotificationsButton.setEnabled(false);
        // Rapid taps at the original Add location must not cancel/reopen it.
        // Explicit Cancel and the Android Back button still close the dialog.
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(ignored -> {
            catalog.unsubscribe(listener);
            if (addRuleDialog == dialog) {
                if (appPickerDialog != null) appPickerDialog.dismiss();
                if (ruleHelpDialog != null) ruleHelpDialog.dismiss();
                addRuleDialog = null;
                if (addRuleButton != null) addRuleButton.setEnabled(true);
                if (activeNotificationsButton != null) activeNotificationsButton.setEnabled(true);
            }
        });
        dialog.setOnShowListener(ignored -> {
            ModernDialog.styleButtons(dialog, false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                // A queued second positive click after dismissal must not save twice.
                if (addRuleDialog != dialog || !dialog.isShowing()) return;
                String value = phrase.getText().toString().trim();
                boolean blank = RuleExpression.isBlank(value);
                if (blank) exactCheck.setChecked(true);
                boolean exactMode = exactCheck.isChecked();
                boolean useAny = !exactMode && any.isChecked();
                if (schedule.isChecked() && minutes[0] == minutes[1]) {
                    Toast.makeText(this, "시작과 종료를 다르게 선택하세요.", Toast.LENGTH_LONG).show();
                    return;
                }
                int scope = profiles.indexOfChild(profiles.findViewById(profiles.getCheckedRadioButtonId()));
                RuleOptions options = new RuleOptions(useAny, scope, schedule.isChecked() ? minutes[0] : -1,
                        schedule.isChecked() ? minutes[1] : -1);
                boolean literalMode = !exactMode && !useAny && initialLiteral
                        && original.keepLiteralOnEdit(value);
                String notificationKey = prefilled && blank
                        && original.packageName.equals(selected[0].packageName) ? original.notificationKey : null;
                if (blank && prefilled && original.notificationKey != null && notificationKey == null) {
                    phrase.setError("대상 앱을 바꾸려면 문구를 입력해 주세요");
                    return;
                }
                if (!exactMode && !literalMode && !RuleMatcher.isValidExpression(value)) {
                    phrase.setError("세미콜론(;) 앞뒤에 문구를 입력해 주세요. 빈 조건은 사용할 수 없습니다.");
                    return;
                }
                boolean unchangedBlank = prefilled && original.matchBlank
                        && original.packageName.equals(selected[0].packageName);
                if (blank && !unchangedBlank && !blankConfirmed[0]) {
                    // An accidental empty save would hide every text-less notification of the
                    // target (or of all apps), so require an explicit confirmation first.
                    String target = selected[0].packageName.isEmpty() ? "모든 앱" : selected[0].label;
                    AlertDialog confirm = ModernDialog.builder(this, "문구 없이 저장할까요?", null)
                            .setView(ModernDialog.messageBody(this, "문구를 비워 두면 " + target
                                    + "에서 제목·본문이 전혀 없는 알림을 모두 숨깁니다."
                                    + (selected[0].packageName.isEmpty()
                                    ? "\n\n대상이 ‘모든 앱’이라 모든 앱의 문구 없는 알림이 숨겨집니다." : "")))
                            .setNegativeButton("취소", null)
                            .setPositiveButton("문구 없이 저장", (d, w) -> {
                                if (addRuleDialog != dialog || !dialog.isShowing()) return;
                                blankConfirmed[0] = true;
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                            }).create();
                    ModernDialog.show(confirm, true);
                    return;
                }
                List<Rule> rules = store.load();
                Rule savedRule;
                if (editing) {
                    int index = -1;
                    for (int i = 0; i < rules.size(); i++) {
                        if (rules.get(i).id == original.id) { index = i; break; }
                    }
                    if (index < 0) {
                        dialog.dismiss();
                        Toast.makeText(this, "규칙이 없어 수정할 수 없습니다", Toast.LENGTH_LONG).show();
                        render();
                        return;
                    }
                    savedRule = new Rule(original.id, selected[0].packageName, selected[0].label,
                            blank ? "" : value, rules.get(index).enabled,
                            literalMode, exactMode, notificationKey, blank,
                            exceptions.getText().toString(), snoozeCheck.isChecked(), options);
                    rules.set(index, savedRule);
                } else {
                    savedRule = new Rule(RuleStore.nextId(rules, System.currentTimeMillis()), selected[0].packageName,
                            selected[0].label, blank ? "" : value, true, literalMode, exactMode,
                            notificationKey, blank, exceptions.getText().toString(), snoozeCheck.isChecked(), options);
                    rules.add(savedRule);
                }
                boolean once = applyOnce != null && applyOnce.isChecked();
                Runnable commit = () -> saveReviewed(dialog, rules, savedRule, editing, fromNotification, once);
                if (savedRule.enabled) preview(dialog, savedRule, rules, source, once, commit);
                else commit.run();
            });
        });
        dialog.show();
        ModernDialog.applyChrome(dialog);
        // Show the form before querying packages or reading the on-disk label cache.
        catalog.subscribe(listener);
    }

    private void preview(AlertDialog editor, Rule rule, List<Rule> rules,
                         FilterService.ActiveNotification source, boolean once, Runnable commit) {
        if (reviewDialog != null && reviewDialog.isShowing()) return;
        TextView report = text("현재 알림을 확인하고 있습니다…", 15, INK, false);
        report.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(report);
        AlertDialog dialog = ModernDialog.builder(this, "적용 미리보기", null)
                .setView(scroll).setNegativeButton("수정", null)
                .setPositiveButton("저장", (d, w) -> {
                    if (addRuleDialog == editor && editor.isShowing()) commit.run();
                }).create();
        reviewDialog = dialog;
        ModernDialog.show(dialog, false);
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setEnabled(false);
        notificationLoader.execute(() -> {
            String result;
            try {
                result = RulePreview.describe(rule, rules, FilterService.activeNotifications(), source,
                        store.protections(), FilterService.minuteNow());
            } catch (RuntimeException unavailable) { result = "현재 알림을 확인하지 못했습니다."; }
            String summary = (store.isPaused() && !once ? "일시정지 중 · 저장만 합니다."
                    : "저장하면 현재 알림을 다시 확인해 한 번 적용합니다.")
                    + "\n" + rule.description() + (rule.snooze24h ? " · 24시간 숨김" : " · 한 번 지우기")
                    + "\n\n" + result;
            runOnUiThread(() -> {
                if (destroying || !dialog.isShowing() || addRuleDialog != editor) return;
                report.setText(summary);
                save.setEnabled(true);
            });
        });
    }

    private void saveReviewed(AlertDialog dialog, List<Rule> rules, Rule savedRule, boolean editing,
                              boolean fromNotification, boolean once) {
        store.save(rules);
        dialog.dismiss();
        if (!RulePreview.contains(savedRule, ruleQuery)) ruleQuery = "";
        expandedApps.add(savedRule.packageName);
        String result = editing ? "규칙 수정됨" : "규칙 추가됨";
        render();
        if (fromNotification && store.isPaused() && !once) {
            Toast.makeText(this, "규칙 추가됨 · 일시정지 유지, 현재 알림은 그대로 둡니다.", Toast.LENGTH_LONG).show();
        } else if (fromNotification) {
            boolean pausedNow = store.isPaused();
            scanInBackground(() -> once ? FilterService.applyCurrentNotificationRuleOnce(savedRule)
                    : FilterService.clearExistingForNewRule(savedRule), count -> {
                String message = count < 0 ? "규칙 추가됨 · 1회 적용하려면 알림 접근 연결을 확인해 주세요"
                        : "규칙 추가됨 · 1회 적용: 기존 알림 " + count + "개 처리 요청";
                if (pausedNow) message += " · 일시정지 유지";
                Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
            });
        } else if (!savedRule.enabled) {
            Toast.makeText(this, result + " · 비활성 상태 유지", Toast.LENGTH_LONG).show();
        } else {
            Rule scanRule = savedRule;
            scanInBackground(() -> FilterService.clearExistingForNewRule(scanRule), existing ->
                    Toast.makeText(getApplicationContext(), existing < 0
                            ? result + " · 기존 알림 확인에는 알림 접근이 필요합니다"
                            : result + " · 기존 알림 " + existing + "개 처리 요청",
                            Toast.LENGTH_LONG).show());
        }
    }

    private static String blankRuleLabel(Rule rule) {
        return rule.notificationKey == null ? "문구 없는 알림" : "문구 없는 동일 알림";
    }

    private void showActiveNotifications() {
        if (activeNotificationsDialog != null || addRuleDialog != null || isFinishing() || isDestroyed()) return;
        LinearLayout content = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // AlertDialog bounds its custom panel after reserving title/actions.
                // Fill that bound so the weighted list receives the remaining space.
                if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.AT_MOST)
                    heightSpec = View.MeasureSpec.makeMeasureSpec(View.MeasureSpec.getSize(heightSpec), View.MeasureSpec.EXACTLY);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), 0);

        CheckBox exactCheck = new CheckBox(this);
        exactCheck.setId(R.id.active_notification_exact);
        LinearLayout exactCard = ModernDialog.optionCard(this, exactCheck,
                "정확히 같은 알람만 제거",
                "선택한 알림과 전체 내용이 정확히 일치할 때만 제거합니다.");
        exactCheck.setOnCheckedChangeListener((buttonView, isChecked) ->
                ModernDialog.updateOptionCard(this, exactCard, exactCheck));
        content.addView(exactCard, new LinearLayout.LayoutParams(-1, -2));

        TextView status = text("현재 알림 확인 중…", 13, ModernDialog.MUTED, false);
        status.setId(R.id.active_notification_status);
        status.setPadding(dp(4), dp(10), dp(4), dp(10));
        content.addView(status, new LinearLayout.LayoutParams(-1, -2));

        ListView list = new ListView(this);
        list.setId(R.id.active_notification_list);
        ModernDialog.styleListView(this, list, 8);
        content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        List<FilterService.ActiveNotification> items = new ArrayList<>();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public FilterService.ActiveNotification getItem(int position) { return items.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                FilterService.ActiveNotification item = getItem(position);
                LinearLayout row;
                TextView name, pkgView, body;
                if (recycled instanceof LinearLayout && ((LinearLayout) recycled).getChildCount() == 3) {
                    // Reuse rows so large notification lists scroll without rebuilding views.
                    row = (LinearLayout) recycled;
                    name = (TextView) row.getChildAt(0);
                    pkgView = (TextView) row.getChildAt(1);
                    body = (TextView) row.getChildAt(2);
                } else {
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setMinimumHeight(dp(64));
                    row.setPadding(dp(14), dp(12), dp(14), dp(12));
                    row.setBackground(ModernDialog.outlinedRipple(MainActivity.this,
                            0x1A2563EB, ModernDialog.SURFACE_MUTED, ModernDialog.BORDER, 1f, 14));
                    name = text("", 15, ModernDialog.INK, true);
                    row.addView(name, new LinearLayout.LayoutParams(-1, -2));
                    pkgView = text("", 11, ModernDialog.HINT, false);
                    row.addView(pkgView, new LinearLayout.LayoutParams(-1, -2));
                    body = text("", 13, ModernDialog.BODY, false);
                    body.setPadding(0, dp(6), 0, 0);
                    row.addView(body, new LinearLayout.LayoutParams(-1, -2));
                }
                name.setText(item.clearable ? item.appName : getString(R.string.fixed_notification, item.appName));
                pkgView.setText(item.packageName);
                body.setText(item.hasText() ? item.text : "문구 없음 · 정확히 같은 알람만 제거");
                body.setTextColor(item.hasText() ? ModernDialog.BODY : ModernDialog.MUTED);
                return row;
            }
        };
        list.setAdapter(adapter);
        AlertDialog dialog = ModernDialog.builder(this, "현재 알림 선택",
                        "알림을 선택한 뒤 수정 창에서 저장해 주세요.")
                .setView(content).setNegativeButton("닫기", null)
                .setPositiveButton("새로고침", null).create();
        activeNotificationsDialog = dialog;
        activeNotificationsButton.setEnabled(false);
        if (addRuleButton != null) addRuleButton.setEnabled(false);
        dialog.setCanceledOnTouchOutside(false);
        final Rule[] draft = {null};
        final FilterService.ActiveNotification[] selectedItem = {null};
        dialog.setOnDismissListener(ignored -> {
            if (activeNotificationsDialog == dialog) {
                activeNotificationsDialog = null;
                activeNotificationsRequest++;
                items.clear();
                if (activeNotificationsButton != null) activeNotificationsButton.setEnabled(true);
                if (addRuleButton != null) addRuleButton.setEnabled(true);
                if (draft[0] != null) showRuleDialog(draft[0], selectedItem[0]);
            }
        });
        Runnable refresh = () -> {
            final int request = ++activeNotificationsRequest;
            items.clear(); adapter.notifyDataSetChanged(); list.setEnabled(false);
            status.setText("현재 알림 확인 중…");
            status.setOnClickListener(null);
            Button refreshBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (refreshBtn != null) refreshBtn.setEnabled(false);
            notificationLoader.execute(() -> {
                List<FilterService.ActiveNotification> result;
                try { result = FilterService.activeNotifications(); }
                catch (RuntimeException unavailable) { result = null; }
                final List<FilterService.ActiveNotification> snapshot = result;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || activeNotificationsDialog != dialog
                            || !dialog.isShowing() || request != activeNotificationsRequest) return;
                    Button btn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                    if (btn != null) btn.setEnabled(true);
                    if (snapshot == null) {
                        status.setText("알림을 읽을 수 없습니다. 여기를 눌러 설정에서 알림 접근을 허용한 뒤 다시 시도해 주세요.");
                        status.setOnClickListener(v -> {
                            dialog.dismiss();
                            startActivity(new Intent(this, SettingsActivity.class));
                        });
                    } else {
                        items.addAll(snapshot); adapter.notifyDataSetChanged(); list.setEnabled(true);
                        status.setText(items.isEmpty() ? "읽을 수 있는 알림이 없습니다. 보안폴더 알림이 없다면 보안폴더의 알림 설정을 확인해 주세요."
                                : "저장 전 적용 대상을 확인하세요. 일시정지 중에는 직접 선택해야 한 번 적용됩니다.");
                    }
                });
            });
        };
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (activeNotificationsDialog != dialog || !dialog.isShowing() || !list.isEnabled()
                    || position < 0 || position >= items.size()) return;
            FilterService.ActiveNotification item = items.get(position);
            list.setEnabled(false);
            selectedItem[0] = item;
            boolean hasText = item.hasText();
            boolean exactOnly = !hasText || exactCheck.isChecked();
            draft[0] = new Rule(0, item.packageName, item.appName, hasText ? item.text : "",
                    true, !exactOnly, exactOnly, hasText ? null : item.key);
            dialog.dismiss();
        });
        dialog.setOnShowListener(ignored -> {
            ModernDialog.styleButtons(dialog, false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> refresh.run());
        });
        dialog.show();
        ModernDialog.applyChrome(dialog);
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        View decor = dialog.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (!dialog.isShowing()) return;
            Rect visible = new Rect(); decor.getWindowVisibleDisplayFrame(visible);
            int height = Math.min(dp(640), Math.round(visible.height() * 0.9f));
            if (height > 0 && Math.abs(dialog.getWindow().getAttributes().height - height) > dp(2))
                dialog.getWindow().setLayout(dialog.getWindow().getAttributes().width, height);
        });
        refresh.run();
    }

    private void showRuleHelp() {
        if (ruleHelpDialog != null || isFinishing() || isDestroyed()) return;
        String guide = "알림의 제목·본문 등에서 문구 일치 여부를 검사합니다.\n\n"
                + "• 기본 포함 문구 (; = AND)\n"
                + "예: 택배;배송 → ‘택배’와 ‘배송’이 모두 포함되면 차단합니다. 단어 순서는 상관없습니다.\n"
                + "알림에서 가져온 문구도 수정하면 ; 로 나눕니다. 원문 그대로 저장하면 ; 도 문자로 비교합니다.\n"
                + "하나 이상 포함(OR)을 켜면 세미콜론으로 나눈 문구 중 하나만 있어도 적용됩니다.\n\n"
                + "• 정확히 같은 알람만 제거\n"
                + "알림의 전체 내용(제목·본문)이 입력한 문구와 정확히 일치할 때만 제거합니다. "
                + "세미콜론(;)도 기호 그대로 비교합니다.\n\n"
                + "• 공통 안내\n"
                + "모든 규칙(포함 문구·일치 문구·예외 문구)에서 띄어쓰기와 줄바꿈은 무시하고 영문 대소문자는 구분하지 않습니다. "
                + "쉼표(,)는 그대로 비교합니다.";
        AlertDialog help = ModernDialog.builder(this, "문구 조건 사용법", null)
                .setView(ModernDialog.messageBody(this, guide))
                .setPositiveButton("확인", null).create();
        ruleHelpDialog = help;
        help.setOnDismissListener(ignored -> {
            if (ruleHelpDialog == help) ruleHelpDialog = null;
        });
        ModernDialog.show(help, false);
    }

    private interface AppSelection { void select(AppOption option); }

    // Shared across activity instances so a scan requested just before leaving still runs.
    private static final java.util.concurrent.ExecutorService SCANNER =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Runs a listener binder scan off the UI thread; the result toast uses the app context. */
    private void scanInBackground(java.util.function.IntSupplier scan, java.util.function.IntConsumer done) {
        SCANNER.execute(() -> {
            int count;
            try { count = scan.getAsInt(); }
            catch (RuntimeException unavailable) { count = -1; }
            final int result = count;
            MAIN.post(() -> done.accept(result));
        });
    }

    private void scheduleConnectionRefresh(LinearLayout renderedRoot, int attempt) {
        if (attempt >= 10) return;
        renderedRoot.postDelayed(() -> {
            // Stop once this screen was rebuilt, closed, or the listener connected.
            if (root != renderedRoot || isFinishing() || isDestroyed()) return;
            if (FilterService.isConnected()) render();
            else scheduleConnectionRefresh(renderedRoot, attempt + 1);
        }, 1000);
    }

    private void showScanResult(int count) {
        Toast.makeText(getApplicationContext(), count < 0 ? "기존 알림을 검사하려면 알림 접근 연결이 필요합니다."
                : "기존 알림 " + count + "개 처리 요청 · 실제 처리 확인 후 이력에 기록합니다.", Toast.LENGTH_LONG).show();
    }

    private void showAppPicker(List<AppOption> apps, AppSelection onSelected) {
        if (appPickerDialog != null || addRuleDialog == null || isFinishing() || isDestroyed()) return;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(4), dp(20), 0);

        EditText search = new EditText(this);
        search.setId(R.id.app_search);
        search.setSingleLine(true);
        search.setHint("앱 이름 또는 패키지 검색");
        ModernDialog.styleInput(this, search);
        search.setMinHeight(dp(50));
        layout.addView(search, new LinearLayout.LayoutParams(-1, -2));
        pickerSearch=search;
        pickerStatus=text("",12,ModernDialog.BLUE_DARK,true);
        pickerStatus.setId(R.id.app_load_status);
        pickerStatus.setPadding(dp(12),dp(7),dp(12),dp(7));
        pickerStatus.setBackground(ModernDialog.ripple(this, 0x222563EB, ModernDialog.SURFACE_TINT, 10));
        pickerStatus.setOnClickListener(v->catalog.refresh());
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.topMargin = dp(8);
        layout.addView(pickerStatus, statusParams);updatePickerStatus();

        ListView list = new ListView(this);
        ModernDialog.styleListView(this, list, 6);
        AppAdapter adapter = new AppAdapter(apps);
        pickerAdapter=adapter;
        list.setAdapter(adapter);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, 0, 1);
        listParams.topMargin = dp(8);
        layout.addView(list, listParams);

        AlertDialog picker = ModernDialog.builder(this, "대상 앱 선택", "규칙을 적용할 앱을 선택하세요.")
                .setView(layout)
                .setNegativeButton("취소", null)
                .create();
        appPickerDialog = picker;
        picker.setCanceledOnTouchOutside(false);
        picker.setOnDismissListener(ignored -> {
            if (appPickerDialog == picker) {appPickerDialog = null;pickerAdapter=null;pickerSearch=null;pickerStatus=null;}
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (appPickerDialog != picker || !picker.isShowing()) return;
            onSelected.select(adapter.getItem(position));
            picker.dismiss();
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        ModernDialog.show(picker, false);
        catalog.refresh();
        picker.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                        | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        View pickerDecor = picker.getWindow().getDecorView();
        pickerDecor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (!picker.isShowing()) return;
            Rect visible = new Rect();
            pickerDecor.getWindowVisibleDisplayFrame(visible);
            int height = Math.min(dp(640), Math.round(visible.height() * 0.9f));
            if (height > 0 && Math.abs(picker.getWindow().getAttributes().height - height) > dp(2)) {
                picker.getWindow().setLayout(picker.getWindow().getAttributes().width, height);
            }
        });
    }

    private List<AppOption> installedApps() {
        List<AppOption> result = new ArrayList<>();
        result.add(new AppOption("", "모든 앱", getDrawable(R.drawable.app_icon)));
        for(AppCatalog.App app:catalog.snapshot())result.add(new AppOption(app.packageName,app.label,null));
        return result;
    }

    private void updatePickerStatus(){
        if(pickerStatus==null)return;
        pickerStatus.setText(appsLoading?"앱 목록 불러오는 중…":appsFailed?"앱 목록 새로고침 실패 · 눌러서 다시 시도":"앱 목록 새로고침");
    }

    private boolean hasAccess() {
        String listeners = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (listeners == null) return false;
        ComponentName self = new ComponentName(this, FilterService.class);
        for (String part : listeners.split(":")) if (self.equals(ComponentName.unflattenFromString(part))) return true;
        return false;
    }

    private static final class AppOption {
        final String packageName;
        final String label;
        final Drawable icon;
        AppOption(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private final class AppAdapter extends BaseAdapter {
        private final List<AppOption> all;
        private final List<AppOption> visible = new ArrayList<>();
        AppAdapter(List<AppOption> all) { this.all = all; filter(""); }

        void filter(String query) {
            String needle = query.trim().toLowerCase(Locale.ROOT);
            visible.clear();
            for (AppOption item : all) {
                if (item.label.toLowerCase(Locale.ROOT).contains(needle)
                        || item.packageName.toLowerCase(Locale.ROOT).contains(needle)) visible.add(item);
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return visible.size(); }
        @Override public AppOption getItem(int position) { return visible.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View reusable, android.view.ViewGroup parent) {
            AppOption item = getItem(position);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setBackground(ModernDialog.outlinedRipple(MainActivity.this,
                    0x1A2563EB, ModernDialog.SURFACE_MUTED, ModernDialog.BORDER, 1f, 14));
            ImageView image = new ImageView(MainActivity.this);
            Drawable cached=item.packageName.isEmpty()?null:catalog.cachedIcon(item.packageName);
            image.setImageDrawable(item.icon!=null?item.icon:cached!=null?cached:getDrawable(R.drawable.app_icon));
            image.setTag(item.packageName);
            if(!item.packageName.isEmpty() && cached==null)catalog.icon(item.packageName,icon->{
                if(item.packageName.equals(image.getTag()) && image.isAttachedToWindow())image.setImageDrawable(icon);
            });
            image.setContentDescription(item.label + " 아이콘");
            row.addView(image, new LinearLayout.LayoutParams(dp(38), dp(38)));
            LinearLayout labels = new LinearLayout(MainActivity.this);
            labels.setOrientation(LinearLayout.VERTICAL);
            labels.addView(text(item.label, 15, ModernDialog.INK, true));
            if (!item.packageName.isEmpty()) labels.addView(text(item.packageName, 11, ModernDialog.MUTED, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.leftMargin = dp(12);
            row.addView(labels, lp);
            return row;
        }
    }
}
