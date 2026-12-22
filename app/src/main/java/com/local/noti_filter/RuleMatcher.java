package com.local.noti_filter;

import java.util.List;
import java.util.Locale;

public final class RuleMatcher {
    private RuleMatcher() {}

    public static boolean matches(List<Rule> rules, String sourcePackage, String notificationText) {
        return matches(rules, sourcePackage, notificationText, true, null);
    }

    static boolean matches(List<Rule> rules, String sourcePackage, String notificationText,
                           boolean includeExact, String alternateText) {
        if (rules == null || sourcePackage == null || notificationText == null) return false;
        String haystack = notificationText.toLowerCase(Locale.ROOT);
        String alternate = alternateText == null ? "" : alternateText.toLowerCase(Locale.ROOT);
        String compactHaystack = null;
        String compactAlternate = null;
        for (Rule rule : rules) {
            if (!rule.enabled || rule.phrase.isEmpty()) continue;
            if (!includeExact && rule.exact) continue;
            if (!rule.packageName.isEmpty() && !rule.packageName.equals(sourcePackage)) continue;
            if (rule.ignoreSpaces) {
                if (compactHaystack == null) compactHaystack = Rule.stripSpaces(haystack);
                if (compactAlternate == null) compactAlternate = Rule.stripSpaces(alternate);
                if (rule.matchesNormalized(compactHaystack)
                        && !rule.excludes(compactHaystack, compactAlternate)) return true;
            } else {
                if (rule.matchesNormalized(haystack) && !rule.excludes(haystack, alternate)) return true;
            }
        }
        return false;
    }

    public static boolean isValidExpression(String expression) {
        return RuleExpression.compile(expression).valid();
    }
    public static boolean matchesExpression(String expression, String notificationText) {
        return notificationText != null && RuleExpression.compile(expression)
                .matchesNormalized(notificationText.toLowerCase(Locale.ROOT));
    }
}
