package com.local.noti_filter;

import java.util.Locale;

public final class Rule {
    final RuleOptions options;
    public final long id;
    public final String packageName;
    public final String appName;
    public final String phrase;
    public final String exceptions;
    private final String[] excludedTerms;
    public final boolean enabled;
    public final boolean snooze24h;
    public final boolean literal;
    public final boolean exact;
    private final String compactPhrase;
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
        this(id, packageName, appName, phrase, enabled, literal, exact, notificationKey, matchBlank,
                exceptions, false);
    }

    Rule(long id, String packageName, String appName, String phrase, boolean enabled,
         boolean literal, boolean exact, String notificationKey, boolean matchBlank, String exceptions,
         boolean snooze24h) {
        this(id, packageName, appName, phrase, enabled, literal, exact, notificationKey,
                matchBlank, exceptions, snooze24h, RuleOptions.DEFAULT);
    }

    Rule(long id, String packageName, String appName, String phrase, boolean enabled,
         boolean literal, boolean exact, String notificationKey, boolean matchBlank, String exceptions,
         boolean snooze24h, RuleOptions options) {
        this.options = options;
        this.snooze24h = snooze24h;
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
        this.compactPhrase = stripSpaces(this.phrase.toLowerCase(Locale.ROOT));
        this.exceptions = normalizeLineEndings(exceptions).trim();
        excludedTerms = this.exceptions.isEmpty() ? new String[0]
                : this.exceptions.toLowerCase(Locale.ROOT).split("[;\n]");
        for (int i = 0; i < excludedTerms.length; i++) {
            excludedTerms[i] = stripSpaces(excludedTerms[i]);
        }
    }

    // Preserve punctuation in untouched notification text, including existing literal rules.
    boolean keepLiteralOnEdit(String value) {
        return phrase.equals(value) || !value.contains(RuleExpression.AND);
    }

    public Rule withEnabled(boolean value) {
        return new Rule(id, packageName, appName, phrase, value, literal, exact,
                notificationKey, matchBlank, exceptions, snooze24h, options);
    }

    String description() {
        return (matchBlank ? "문구 없음" : (exact ? "정확히 " : options.any ? "하나 이상 " : "포함 ") + phrase)
                + " · " + options.summary();
    }

    boolean matchesBlankNotification(String sourcePackage, String key) {
        return enabled && matchBlank && sourcePackage != null
                && (packageName.isEmpty() || packageName.equals(sourcePackage))
                && (notificationKey == null || notificationKey.equals(key));
    }

    static String normalizeLineEndings(String value) {
        if (value == null) return "";
        return value.indexOf('\r') < 0 ? value : value.replace("\r\n", "\n").replace('\r', '\n');
    }

    static String stripSpaces(String value) {
        if (value == null || value.isEmpty()) return "";
        int first = -1;
        for (int i = 0; i < value.length();) {
            int c = value.codePointAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                first = i;
                break;
            }
            i += Character.charCount(c);
        }
        if (first < 0) return value;
        StringBuilder out = new StringBuilder(value.length());
        out.append(value, 0, first);
        for (int i = first; i < value.length();) {
            int c = value.codePointAt(i);
            int len = Character.charCount(c);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                out.append(value, i, i + len);
            }
            i += len;
        }
        return out.toString();
    }

    boolean excludes(String text, String alternate) {
        for (String term : excludedTerms) {
            if (!RuleExpression.isBlank(term) && (text.contains(term) || alternate.contains(term))) return true;
        }
        return false;
    }

    boolean matchesNormalized(String text) {
        if (exact) {
            return !phrase.isEmpty() && text.equals(compactPhrase);
        }
        if (literal) {
            return !phrase.isEmpty() && text.contains(compactPhrase);
        }
        RuleExpression expression = compiledExpression;
        if (expression == null) {
            expression = RuleExpression.compile(phrase);
            compiledExpression = expression;
        }
        return expression.matchesNormalized(text, options.any);
    }
}
