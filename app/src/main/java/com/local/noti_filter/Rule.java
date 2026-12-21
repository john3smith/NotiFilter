package com.local.noti_filter;

import java.util.Locale;

public final class Rule {
    public final long id;
    public final String packageName;
    public final String appName;
    public final String phrase;
    public final String exceptions;
    private final String[] excludedTerms;
    public final boolean enabled;
    public final boolean literal;
    public final boolean exact;
    final String notificationKey;
    final boolean matchBlank;
    // Bound to this immutable rule's lifetime, independent of shared-cache eviction.
    private volatile RuleExpression compiledExpression;

    public Rule(long id, String packageName, String appName, String phrase, boolean enabled) {
        this(id, packageName, appName, phrase, enabled, false, false);
    }

    public Rule(long id, String packageName, String appName, String phrase, boolean enabled, boolean literal) {
        this(id, packageName, appName, phrase, enabled, literal, false);
    }

    public Rule(long id, String packageName, String appName, String phrase, boolean enabled,
                boolean literal, boolean exact) {
        this(id, packageName, appName, phrase, enabled, literal, exact, null);
    }

    Rule(long id, String packageName, String appName, String phrase, boolean enabled,
         boolean literal, boolean exact, String notificationKey) {
        this(id, packageName, appName, phrase, enabled, literal, exact, notificationKey, false);
    }

    Rule(long id, String packageName, String appName, String phrase, boolean enabled,
         boolean literal, boolean exact, String notificationKey, boolean matchBlank) {
        this(id, packageName, appName, phrase, enabled, literal, exact, notificationKey, matchBlank, "");
    }

    Rule(long id, String packageName, String appName, String phrase, boolean enabled,
         boolean literal, boolean exact, String notificationKey, boolean matchBlank, String exceptions) {
        this.exceptions = normalizeLineEndings(exceptions).trim();
        excludedTerms = this.exceptions.isEmpty() ? new String[0]
                : this.exceptions.toLowerCase(Locale.ROOT).split("[;\n]");
        for (int i = 0; i < excludedTerms.length; i++) excludedTerms[i] = excludedTerms[i].trim();
        this.id = id;
        this.packageName = packageName == null ? "" : packageName;
        this.appName = appName == null ? "" : appName;
        this.exact = exact;
        this.literal = !exact && literal;
        this.phrase = phrase == null ? "" : normalizeLineEndings(phrase).trim();
        this.enabled = enabled;
        this.notificationKey = exact && this.phrase.isEmpty() && !this.packageName.isEmpty()
                && notificationKey != null && !notificationKey.isEmpty() ? notificationKey : null;
        this.matchBlank = exact && this.phrase.isEmpty() && (notificationKey == null
                ? matchBlank : this.notificationKey != null);
    }

    // Preserve punctuation in untouched notification text, including existing literal rules.
    boolean keepLiteralOnEdit(String value) {
        return phrase.equals(value) || !value.contains(RuleExpression.AND);
    }

    public Rule withEnabled(boolean value) {
        return new Rule(id, packageName, appName, phrase, value, literal, exact, notificationKey, matchBlank, exceptions);
    }

    boolean matchesBlankNotification(String sourcePackage, String key) {
        return enabled && matchBlank && sourcePackage != null
                && (packageName.isEmpty() || packageName.equals(sourcePackage))
                && (notificationKey == null || notificationKey.equals(key));
    }

    static String normalizeLineEndings(String value) {
        return value.indexOf('\r') < 0 ? value : value.replace("\r\n", "\n").replace('\r', '\n');
    }

    boolean excludes(String text, String alternate) {
        for (String term : excludedTerms) {
            if (!RuleExpression.isBlank(term) && (text.contains(term) || alternate.contains(term))) return true;
        }
        return false;
    }

    boolean matchesNormalized(String text) {
        if (exact) {
            return !phrase.isEmpty()
                    && normalizeLineEndings(text).trim().equals(phrase.toLowerCase(Locale.ROOT));
        }
        if (literal) {
            return !phrase.isEmpty()
                    && normalizeLineEndings(text).contains(phrase.toLowerCase(Locale.ROOT));
        }
        RuleExpression expression = compiledExpression;
        if (expression == null) {
            expression = RuleExpression.compile(phrase);
            compiledExpression = expression;
        }
        return expression.matchesNormalized(text);
    }
}
