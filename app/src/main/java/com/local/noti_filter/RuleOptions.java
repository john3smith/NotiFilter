package com.local.noti_filter;

/** Optional matching behavior for a rule. */
final class RuleOptions {
    static final RuleOptions DEFAULT = new RuleOptions(false);
    final boolean any;

    RuleOptions(boolean any) {
        this.any = any;
    }

    static boolean validLegacySchedule(int start, int end) {
        return (start == -1 && end == -1)
                || (start >= 0 && start < 1440 && end >= 0 && end < 1440 && start != end);
    }
}
