package com.local.noti_filter;

import java.util.Locale;

/** Daily interval in local wall-clock minutes. The end is exclusive. */
final class RuleOptions {
    static final int ALL = 0, HERE = 1, OTHER = 2;
    static final RuleOptions DEFAULT = new RuleOptions(false, ALL, -1, -1);
    final boolean any;
    final int profile, start, end;

    RuleOptions(boolean any, int profile, int start, int end) {
        if (profile < ALL || profile > OTHER || !valid(start, end)) throw new IllegalArgumentException();
        this.any = any;
        this.profile = profile;
        this.start = start;
        this.end = end;
    }

    static boolean valid(int start, int end) {
        return (start == -1 && end == -1)
                || (start >= 0 && start < 1440 && end >= 0 && end < 1440 && start != end);
    }

    boolean applies(boolean other, int minute) {
        if (profile != ALL && other != (profile == OTHER)) return false;
        if (start < 0) return true;
        return start < end ? minute >= start && minute < end : minute >= start || minute < end;
    }

    static String clock(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    String summary() {
        String scope = profile == HERE ? "이 프로필" : profile == OTHER ? "다른 프로필만" : "모든 프로필";
        return scope + (start < 0 ? "" : " · " + clock(start) + "–" + clock(end));
    }
}
