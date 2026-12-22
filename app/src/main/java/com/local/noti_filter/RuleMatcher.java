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
        String compactHaystack = null;
        String compactAlternate = null;
        for (Rule rule : rules) {
            if (!rule.enabled || rule.phrase.isEmpty()) continue;
            if (!includeExact && rule.exact) continue;
            if (!rule.packageName.isEmpty() && !rule.packageName.equals(sourcePackage)) continue;
            if (compactHaystack == null) {
                compactHaystack = Rule.stripSpaces(notificationText.toLowerCase(Locale.ROOT));
                compactAlternate = alternateText == null ? ""
                        : Rule.stripSpaces(alternateText.toLowerCase(Locale.ROOT));
            }
            if (rule.matchesNormalized(compactHaystack)
                    && !rule.excludes(compactHaystack, compactAlternate)) return true;
        }
        return false;
    }

    public static boolean isValidExpression(String expression) {
        return RuleExpression.compile(expression).valid();
    }
    public static boolean matchesExpression(String expression, String notificationText) {
        return notificationText != null && RuleExpression.compile(expression)
                .matchesNormalized(Rule.stripSpaces(notificationText.toLowerCase(Locale.ROOT)));
    }
}
