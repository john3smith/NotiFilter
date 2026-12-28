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
        final Rule rule;
        Pending(StatusBarNotification sbn, Match match, long now) {
            pkg = sbn.getPackageName(); text = match.text;
            rule = match.rule;
            requestedAt = now;
            postTime = sbn.getPostTime();
            this.action = match.action;
        }
    }

    enum Action {
        SKIP, DISMISS, SNOOZE;

        boolean confirmed(int reason) {
            return (this == DISMISS && reason == REASON_LISTENER_CANCEL)
                    || (this == SNOOZE && reason == REASON_SNOOZED);
        }
    }

    // A group summary may cover unrelated notifications. Never target it directly.
    static Action actionFor(boolean snooze, boolean summary, boolean clearable) {
        if (summary) return Action.SKIP;
        if (snooze) return Action.SNOOZE;
        return clearable ? Action.DISMISS : Action.SKIP;
    }

    private static boolean isSummary(StatusBarNotification sbn) {
        return (sbn.getNotification().flags & Notification.FLAG_GROUP_SUMMARY) != 0;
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

    static String requestKey(String key, long time) { return time + ":" + key; }

    @Override public void onNotificationRemoved(StatusBarNotification sbn, RankingMap ranking, int reason) {
        if (sbn == null) return;
        Pending record = pending.remove(requestKey(sbn.getKey(), sbn.getPostTime()));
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
        rules.hit(record.rule.id);
        HistoryStore.get(this).record(System.currentTimeMillis(), record.pkg, label, record.text, icon,
                record.rule.description(), record.action == Action.SNOOZE);
    }

    private boolean filter(StatusBarNotification sbn, List<Rule> rules) {
        Match matched = match(rules, sbn);
        if (matched == null) return false;
        Action action = matched.action;
        String token = requestKey(sbn.getKey(), sbn.getPostTime());
        try {
            // Posted events and picker scans can refer to an older version of this key.
            StatusBarNotification[] active = getActiveNotifications(new String[]{sbn.getKey()});
            if (active == null || active.length != 1 || active[0] == null) return false;
            StatusBarNotification current = active[0];
            if (!sbn.getKey().equals(current.getKey()) || sbn.getPostTime() != current.getPostTime()
                    || !matched.sameAs(match(rules, current))) return false;
            long now = SystemClock.elapsedRealtime();
            if (!pending.offer(token, () -> new Pending(sbn, matched, now), now,
                    previous -> previous.postTime == sbn.getPostTime())) return false;
            if (action == Action.DISMISS) cancelNotification(sbn.getKey());
            else snoozeNotification(sbn.getKey(), HIDE_DURATION_MS);
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            pending.remove(token); return false;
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
        final String key, original, visible;
        final boolean clearable, other, publicRow;
        ActiveNotification(String packageName, String appName, String original, String visible,
                           long postedAt, String key, boolean clearable, boolean other, boolean publicRow) {
            this.original = original;
            this.visible = visible;
            this.clearable = clearable;
            this.other = other;
            this.publicRow = publicRow;
            String text = publicRow || RuleExpression.isBlank(original) ? visible : original;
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
                // A non-clearable notification may still be eligible for the new rule's snooze.
                if (isSummary(sbn)) continue;
                String pkg = sbn.getPackageName();
                if (pkg == null || pkg.isEmpty()) continue;
                String label = pkg;
                try { label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
                catch (PackageManager.NameNotFoundException | RuntimeException unavailable) { /* Use package. */ }
                String original = notificationText(sbn.getNotification()).trim();
                String visible = publicText(sbn.getNotification()).trim();
                boolean other = !sbn.getUser().equals(android.os.Process.myUserHandle());
                if (other) label += " · 다른 프로필";
                boolean hasOriginal = !RuleExpression.isBlank(original);
                result.add(new ActiveNotification(pkg, label, original, visible,
                        sbn.getPostTime(), sbn.getKey(), sbn.isClearable(), other, false));
                if (hasOriginal && !RuleExpression.isBlank(visible) && !visible.equals(original)) {
                    result.add(new ActiveNotification(pkg, label + " · 내용 숨김 표시", original, visible,
                            sbn.getPostTime(), sbn.getKey(), sbn.isClearable(), other, true));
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
            if (respectPause && service.rules.isPaused()) break;
            if (service.filter(sbn, rules)) requested++;
        }
        return requested;
    }

    static final class Match {
        final String text;
        final Action action;
        final Rule rule;
        Match(String text, Action action) { this(text, action, null); }
        Match(String text, Action action, Rule rule) {
            this.rule = rule;
            this.text = text;
            this.action = action;
        }
        boolean sameAs(Match other) {
            return other != null && action == other.action && text.equals(other.text);
        }
    }

    static int minuteNow() {
        java.time.LocalTime time = java.time.LocalTime.now();
        return time.getHour() * 60 + time.getMinute();
    }

    static boolean protectedText(String protection, String original, String visible) {
        if (protection == null || protection.isEmpty()) return false;
        String a = Rule.stripSpaces(original.toLowerCase(java.util.Locale.ROOT));
        String b = Rule.stripSpaces(visible.toLowerCase(java.util.Locale.ROOT));
        for (String term : protection.toLowerCase(java.util.Locale.ROOT).split("[;\\n]")) {
            term = Rule.stripSpaces(term);
            if (!term.isEmpty() && (a.contains(term) || b.contains(term))) return true;
        }
        return false;
    }

    static Match evaluate(List<Rule> rules, String pkg, String original, String visible, String key,
                          boolean clearable, boolean other, int minute, String protection) {
        if (protectedText(protection, original, visible)) return null;
        List<Rule> eligible = new java.util.ArrayList<>();
        for (Rule rule : rules) if (rule.enabled && rule.options.applies(other, minute)
                && (rule.packageName.isEmpty() || rule.packageName.equals(pkg))) eligible.add(rule);
        return match(eligible, pkg, original, visible, key, clearable);
    }

    private Match match(List<Rule> rules, StatusBarNotification sbn) {
        if (isSummary(sbn)) return null;
        return evaluate(rules, sbn.getPackageName(), notificationText(sbn.getNotification()),
                publicText(sbn.getNotification()), sbn.getKey(), sbn.isClearable(),
                !sbn.getUser().equals(android.os.Process.myUserHandle()), minuteNow(), this.rules.protections());
    }

    static String matchingText(List<Rule> rules, String sourcePackage, String original, String visible) {
        return matchingText(rules, sourcePackage, original, visible, null);
    }

    static String matchingText(List<Rule> rules, String sourcePackage, String original, String visible,
                               String notificationKey) {
        Match result = match(rules, sourcePackage, original, visible, notificationKey, true);
        return result == null ? null : result.text;
    }

    static Match match(List<Rule> rules, String sourcePackage, String original, String visible,
                       String notificationKey, boolean clearable) {
        boolean hasOriginal = original != null && !RuleExpression.isBlank(original);
        boolean hasVisible = visible != null && !RuleExpression.isBlank(visible);
        Rule chosen = null;
        String text = "";
        if (hasOriginal) {
            chosen = RuleMatcher.find(rules, sourcePackage, original, true, visible);
            text = original;
        }
        // Never match an exact rule against a shorter public version when original text exists.
        if (hasVisible && (chosen == null || !chosen.snooze24h)) {
            Rule replacement = RuleMatcher.find(rules, sourcePackage, visible, !hasOriginal, original);
            if (replacement != null && (chosen == null || replacement.snooze24h)) {
                chosen = replacement;
                text = visible;
            }
        }
        if (!hasOriginal && !hasVisible) {
            for (Rule rule : rules) {
                if (!rule.matchesBlankNotification(sourcePackage, notificationKey)) continue;
                chosen = rule;
                if (rule.snooze24h) break;
            }
        }
        if (chosen == null) return null;
        Action action = actionFor(chosen.snooze24h, false, clearable);
        return action == Action.SKIP ? null : new Match(text, action, chosen);
    }

    private static String publicText(Notification notification) {
        // Read only the public replacement supplied by Android; never recover
        // protected content or recursively follow an untrusted publicVersion.
        return notification == null ? "" : notificationText(notification.publicVersion);
    }

    private static String notificationText(Notification notification) {
        if (notification == null) return "";
        Bundle extras = notification.extras;
        if (extras == null) return "";
        try {
            CharSequence[] messages = messagingTexts(extras);
            if (messages != null && messages.length > 0) {
                return conversationText(extras.getCharSequence(Notification.EXTRA_TITLE), messages);
            }
            // Some chat apps supply only the current compact message and an expanded transcript.
            CharSequence body = extras.getCharSequence(Notification.EXTRA_TEXT);
            if (Notification.CATEGORY_MESSAGE.equals(notification.category) && !isBlank(body))
                return conversationText(extras.getCharSequence(Notification.EXTRA_TITLE), new CharSequence[]{body});
            return extractText(
                    extras.getCharSequence(Notification.EXTRA_TITLE),
                    extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
                    extras.getCharSequence(Notification.EXTRA_TEXT),
                    extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                    extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES),
                    extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
                    extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT));
        } catch (RuntimeException malformed) { return ""; }
    }

    // MessagingStyle can duplicate old messages in expanded text, summaries and lines.
    static String conversationText(CharSequence title, CharSequence[] messages) {
        return extractText(title, null, null, null, null, null, null, messageFallback(messages));
    }

    // A prior message in the chat must not trigger removal of the newest one.
    static CharSequence[] messageFallback(CharSequence[] messages) {
        if (messages == null || messages.length < 2) return messages;
        return new CharSequence[]{messages[messages.length - 1]};
    }

    /** MessagingStyle bodies; some chat apps leave EXTRA_TEXT empty and only fill these. */
    private static CharSequence[] messagingTexts(Bundle extras) {
        android.os.Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages == null || messages.length == 0) return null;
        android.os.Parcelable last = messages[messages.length - 1];
        if (!(last instanceof Bundle)) return new CharSequence[]{""};
        CharSequence body = ((Bundle) last).getCharSequence("text");
        return new CharSequence[]{body == null ? "" : body};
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
