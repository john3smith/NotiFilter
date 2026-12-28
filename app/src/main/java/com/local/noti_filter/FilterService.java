package com.local.noti_filter;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashSet;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

public final class FilterService extends NotificationListenerService {
    private static final long HIDE_DURATION_MS = 24L * 60 * 60 * 1000;
    private static volatile WeakReference<FilterService> connected = new WeakReference<>(null);
    private RuleStore rules;
    @Override public void onCreate() { super.onCreate(); rules = new RuleStore(this); }
    private final PendingRemovals<Pending> pending = new PendingRemovals<>(1000, 30000, item -> item.requestedAt);
    private static final class Pending {
        final String pkg, text;
        final long requestedAt, postTime;
        final Action action;
        Pending(StatusBarNotification sbn, String matchedText, long now, Action action) {
            pkg = sbn.getPackageName(); text = matchedText;
            requestedAt = now;
            postTime = sbn.getPostTime();
            this.action = action;
        }
    }

    enum Action {
        SKIP, DISMISS, SNOOZE;

        boolean confirmed(int reason) {
            return (this == DISMISS && reason == REASON_LISTENER_CANCEL)
                    || (this == SNOOZE && reason == REASON_SNOOZED);
        }
    }

    // Telegram may update one key with new messages for the same conversation.
    // Never snooze that key or dismiss a summary (which could clear other chats).
    static Action actionFor(String pkg, boolean summary, boolean clearable) {
        if ("org.telegram.messenger".equals(pkg) || "org.telegram.messenger.web".equals(pkg)
                || "org.telegram.messenger.beta".equals(pkg) || "org.thunderdog.challegram".equals(pkg)) {
            return summary || !clearable ? Action.SKIP : Action.DISMISS;
        }
        return Action.SNOOZE;
    }

    private static Action actionFor(StatusBarNotification sbn) {
        return actionFor(sbn.getPackageName(),
                (sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0, sbn.isClearable());
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        connected = new WeakReference<>(this);
        // A reconnect (including profile availability changes) need not repost
        // notifications that were already present while the listener was offline.
        clearExistingForEnabledRules();
    }

    @Override public void onListenerDisconnected() {
        pending.clear();
        // Only clear our own registration; a newer instance may already be connected.
        if (connected.get() == this) connected = new WeakReference<>(null);
        super.onListenerDisconnected();
        // The system may unbind the listener (e.g. after an app update or memory pressure)
        // without rebinding it; ask for a rebind so filtering resumes while access is granted.
        requestReconnect(this);
    }

    /** Listener is bound and receiving callbacks, not merely granted in Settings. */
    public static boolean isConnected() { return connected.get() != null; }

    /** Requests a rebind; harmless when access is not granted or the listener is already bound. */
    public static void requestReconnect(android.content.Context context) {
        try {
            requestRebind(new android.content.ComponentName(context, FilterService.class));
        } catch (RuntimeException unavailable) {
            // Access revoked or system unavailable; the UI keeps reporting the disconnected state.
        }
    }

    @Override public void onDestroy() {
        if (connected.get() == this) connected = new WeakReference<>(null);
        pending.clear();
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        RuleStore store = rules;
        if (store.isPaused()) return;
        filter(sbn, store.load());
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn, RankingMap ranking, int reason) {
        if (sbn == null) return;
        Pending record = pending.remove(sbn.getKey());
        if (record == null || !record.action.confirmed(reason)
                || (record.action == Action.DISMISS && record.postTime != sbn.getPostTime())
                || SystemClock.elapsedRealtime() - record.requestedAt > 30000) return;
        String label = record.pkg;
        Drawable icon = getDrawable(R.drawable.app_icon);
        try {
            PackageManager pm = getPackageManager();
            label = pm.getApplicationLabel(pm.getApplicationInfo(record.pkg, 0)).toString();
            icon = pm.getApplicationIcon(record.pkg);
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            // Keep package and a fallback icon even if the source app was uninstalled.
        }
        HistoryStore.get(this).record(System.currentTimeMillis(), record.pkg, label, record.text, icon);
    }

    private boolean filter(StatusBarNotification sbn, List<Rule> rules) {
        Action action = actionFor(sbn);
        if (action == Action.SKIP) return false;
        String matched = matchingText(rules, sbn);
        if (matched == null) return false;
        try {
            if (action == Action.DISMISS) {
                // Posted events and picker scans can refer to an older version of this key.
                StatusBarNotification[] active = getActiveNotifications(new String[]{sbn.getKey()});
                if (active == null || active.length != 1 || active[0] == null) return false;
                StatusBarNotification current = active[0];
                if (!sbn.getKey().equals(current.getKey()) || sbn.getPostTime() != current.getPostTime()
                        || actionFor(current) != action || !matched.equals(matchingText(rules, current))) return false;
            }
            long now = SystemClock.elapsedRealtime();
            if (!pending.offer(sbn.getKey(), () -> new Pending(sbn, matched, now, action), now)) return false;
            if (action == Action.DISMISS) cancelNotification(sbn.getKey());
            else snoozeNotification(sbn.getKey(), HIDE_DURATION_MS);
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            pending.remove(sbn.getKey()); return false;
        }
    }

    // User-triggered scans only; disabled rules and the global pause are respected.
    public static int clearExistingForNewRule(Rule rule) {
        return clearExisting(Collections.singletonList(rule));
    }

    // Explicit picker action: scan only this rule once, without resuming the filter.
    public static int applyCurrentNotificationRuleOnce(Rule rule) {
        return clearExisting(Collections.singletonList(rule), false);
    }

    public static int clearExistingForEnabledRules() {
        FilterService service = connected.get();
        return service == null ? -1 : clearExisting(service.rules.load());
    }

    /** Transient snapshot; only the selected notification becomes a saved rule. */
    public static final class ActiveNotification {
        public final String packageName, appName, text;
        public final long postedAt;
        final String key;
        ActiveNotification(String packageName, String appName, String text, long postedAt, String key) {
            this.packageName = packageName;
            this.appName = appName;
            this.text = text;
            this.postedAt = postedAt;
            this.key = key;
        }
        boolean hasText() {
            return !RuleExpression.isBlank(text);
        }
    }

    // Off the UI thread: listener binder and app labels can be slow.
    // null means unavailable; empty means a successful empty snapshot.
    public static List<ActiveNotification> activeNotifications() {
        FilterService service = connected.get();
        if (service == null) return null;
        try {
            StatusBarNotification[] active = service.getActiveNotifications();
            if (active == null) return null;
            List<ActiveNotification> result = new java.util.ArrayList<>();
            PackageManager pm = service.getPackageManager();
            for (StatusBarNotification sbn : active) {
                if (sbn == null || service.getPackageName().equals(sbn.getPackageName())) continue;
                Action action = actionFor(sbn);
                if (action == Action.SKIP) continue;
                String pkg = sbn.getPackageName();
                if (pkg == null || pkg.isEmpty()) continue;
                String label = pkg;
                try { label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
                catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { /* Use package. */ }
                String original = notificationText(sbn.getNotification(), action).trim();
                String visible = publicText(sbn.getNotification(), action).trim();
                if (!sbn.getUser().equals(android.os.Process.myUserHandle())) label += " · 다른 프로필";
                boolean hasOriginal = !RuleExpression.isBlank(original);
                result.add(new ActiveNotification(pkg, label, hasOriginal ? original : visible,
                        sbn.getPostTime(), sbn.getKey()));
                if (hasOriginal && !RuleExpression.isBlank(visible) && !visible.equals(original)) {
                    result.add(new ActiveNotification(pkg, label + " · 내용 숨김 표시", visible,
                            sbn.getPostTime(), sbn.getKey()));
                }
            }
            result.sort((a, b) -> Long.compare(b.postedAt, a.postedAt));
            return result;
        } catch (SecurityException | IllegalStateException unavailable) { return null; }
    }

    private static int clearExisting(List<Rule> rules) {
        return clearExisting(rules, true);
    }

    private static int clearExisting(List<Rule> rules, boolean respectPause) {
        FilterService service = connected.get();
        if (service == null) return -1;
        if (respectPause && service.rules.isPaused()) return 0;
        StatusBarNotification[] active;
        try {
            active = service.getActiveNotifications();
        } catch (SecurityException | IllegalStateException unavailable) {
            return -1;
        }
        if (active == null) return -1;
        int requested = 0;
        for (StatusBarNotification sbn : active) {
            if (sbn == null || service.getPackageName().equals(sbn.getPackageName())) continue;
            if (service.filter(sbn, rules)) requested++;
        }
        return requested;
    }

    private static String matchingText(List<Rule> rules, StatusBarNotification sbn) {
        Action action = actionFor(sbn);
        return matchingText(rules, sbn.getPackageName(),
                notificationText(sbn.getNotification(), action),
                publicText(sbn.getNotification(), action), sbn.getKey());
    }

    static String matchingText(List<Rule> rules, String sourcePackage, String original, String visible) {
        return matchingText(rules, sourcePackage, original, visible, null);
    }

    static String matchingText(List<Rule> rules, String sourcePackage, String original, String visible,
                               String notificationKey) {
        boolean originalBlank = original == null || RuleExpression.isBlank(original);
        boolean visibleBlank = visible == null || RuleExpression.isBlank(visible);
        if (!originalBlank) {
            if (RuleMatcher.matches(rules, sourcePackage, original, true, visible)) return original;
            // Each representation must match independently. When original text is present,
            // do not let exact rules match a shorter redacted publicVersion.
            return !visibleBlank && RuleMatcher.matches(rules, sourcePackage, visible, false, original)
                    ? visible : null;
        }
        if (!visibleBlank) return RuleMatcher.matches(rules, sourcePackage, visible) ? visible : null;
        for (Rule rule : rules) {
            if (rule.matchesBlankNotification(sourcePackage, notificationKey)) return "";
        }
        return null;
    }

    private static String publicText(Notification notification, Action action) {
        // Read only the public replacement supplied by Android; never recover
        // protected content or recursively follow an untrusted publicVersion.
        return notification == null ? "" : notificationText(notification.publicVersion, action);
    }

    private static String notificationText(Notification notification, Action action) {
        if (notification == null) return "";
        Bundle extras = notification.extras;
        if (extras == null) return "";
        try {
            return extractText(
                    extras.getCharSequence(Notification.EXTRA_TITLE),
                    extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
                    extras.getCharSequence(Notification.EXTRA_TEXT),
                    extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                    extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES),
                    extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
                    extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT),
                    messageFallback(action, messagingTexts(extras)));
        } catch (RuntimeException malformed) { return ""; }
    }

    // A prior message in the chat must not trigger removal of the newest one.
    static CharSequence[] messageFallback(Action action, CharSequence[] messages) {
        if (action != Action.DISMISS || messages == null || messages.length < 2) return messages;
        return new CharSequence[]{messages[messages.length - 1]};
    }

    /** MessagingStyle bodies; some chat apps leave EXTRA_TEXT empty and only fill these. */
    private static CharSequence[] messagingTexts(Bundle extras) {
        android.os.Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0) return null;
        java.util.ArrayList<CharSequence> result = new java.util.ArrayList<>();
        for (android.os.Parcelable item : messages) {
            if (!(item instanceof Bundle)) continue;
            Bundle message = (Bundle) item;
            CharSequence text = message.getCharSequence("text");
            if (text == null) continue;
            CharSequence sender = message.getCharSequence("sender");
            result.add(sender == null || sender.length() == 0 ? text : sender + ": " + text);
        }
        return result.isEmpty() ? null : result.toArray(new CharSequence[0]);
    }

    static String extractText(CharSequence title, CharSequence titleBig, CharSequence body,
                              CharSequence bigText, CharSequence[] lines,
                              CharSequence subText, CharSequence summaryText) {
        return extractText(title, titleBig, body, bigText, lines, subText, summaryText, null);
    }

    static String extractText(CharSequence title, CharSequence titleBig, CharSequence body,
                              CharSequence bigText, CharSequence[] lines,
                              CharSequence subText, CharSequence summaryText,
                              CharSequence[] messages) {
        StringBuilder text = new StringBuilder();
        append(text, title);
        append(text, titleBig);
        append(text, body);
        append(text, bigText);
        boolean hasBody = !isBlank(body) || !isBlank(bigText);
        if (lines != null) for (CharSequence line : lines) {
            append(text, line);
            if (!isBlank(line)) hasBody = true;
        }
        // Only fall back to conversation messages when no body exists, so text (and exact rules
        // saved from it) stays identical for notifications that already provide a body.
        if (!hasBody && messages != null) for (CharSequence message : messages) append(text, message);
        append(text, subText);
        append(text, summaryText);
        // Expanded notifications often repeat the compact body; display it once.
        // CRLF/CR must split the same way as LF or duplicated lines survive with a trailing '\r'.
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String part : Rule.normalizeLineEndings(text.toString()).split("\\n"))
            if (!part.isEmpty()) unique.add(part);
        return String.join("\n", unique);
    }

    private static boolean isBlank(CharSequence value) {
        return value == null || RuleExpression.isBlank(value.toString());
    }

    private static void append(StringBuilder out, CharSequence value) {
        if (value != null) out.append(value).append('\n');
    }
}
