package com.local.noti_filter;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class RulePreview {
    private RulePreview() {}

    static boolean contains(Rule rule, String query) {
        String text = (rule.packageName.isEmpty() ? "모든 앱" : rule.appName) + "\n"
                + rule.packageName + "\n" + rule.phrase + "\n" + rule.exceptions;
        return Rule.stripSpaces(text.toLowerCase(Locale.ROOT))
                .contains(Rule.stripSpaces(query.toLowerCase(Locale.ROOT)));
    }

    private static boolean similar(Rule a, Rule b) {
        if (!b.enabled || b.id == a.id || a.matchBlank != b.matchBlank) return false;
        if (!a.packageName.isEmpty() && !b.packageName.isEmpty() && !a.packageName.equals(b.packageName)) return false;
        if (a.options.profile != 0 && b.options.profile != 0 && a.options.profile != b.options.profile) return false;
        if (a.notificationKey != null && b.notificationKey != null && !a.notificationKey.equals(b.notificationKey))
            return false;
        return Rule.stripSpaces(a.phrase).equalsIgnoreCase(Rule.stripSpaces(b.phrase));
    }

    static String describe(Rule rule, List<Rule> all, List<FilterService.ActiveNotification> items,
                           FilterService.ActiveNotification selected, String protect, int minute) {
        StringBuilder details = new StringBuilder();
        int matches = 0, conflicts = 0, skipped = 0;
        StringBuilder warnings = new StringBuilder();
        for (Rule other : all) {
            if (similar(rule, other)) {
                warnings.append("같은 문구의 활성 규칙이 있습니다. 시간대와 예외에 따라 겹칠 수 있습니다.\n");
                break;
            }
        }
        if (selected != null) {
            if (selected.publicRow && rule.exact && !RuleExpression.isBlank(selected.original))
                warnings.append("‘내용 숨김 표시’는 원문이 있으면 정확히 일치로 비교하지 않습니다. 원문을 선택하거나 포함 조건을 사용하세요.\n");
            if (!selected.clearable && !rule.snooze24h)
                warnings.append("선택한 알림은 고정되어 한 번 지울 수 없습니다.\n");
            if (FilterService.protectedText(protect, selected.original, selected.visible))
                warnings.append("선택한 알림은 공통 예외가 보호합니다.\n");
            if (!rule.options.applies(selected.other, minute))
                warnings.append("선택한 알림의 프로필 또는 현재 시간이 조건 밖입니다.\n");
        }
        if (rule.options.start >= 0 && !rule.options.applies(rule.options.profile == RuleOptions.OTHER, minute))
            warnings.append("지금은 적용 시간대가 아닙니다.\n");
        if (items == null) return warnings + "알림 접근이 연결되지 않아 현재 알림을 확인하지 못했습니다.";
        for (FilterService.ActiveNotification n : items) {
            if (n.publicRow || !rule.options.applies(n.other, minute)) continue;
            FilterService.Match hit = FilterService.match(Collections.singletonList(rule), n.packageName,
                    n.original, n.visible, n.key, true);
            if (hit == null) continue;
            boolean protectedNow = FilterService.protectedText(protect, n.original, n.visible);
            boolean fixed = !n.clearable && !rule.snooze24h;
            if (protectedNow || fixed) {
                skipped++;
                details.append("\n\n").append(n.appName).append(protectedNow ? " · 공통 예외" : " · 지우기 불가");
                continue;
            }
            matches++;
            details.append("\n\n").append(n.appName).append(rule.snooze24h ? " · 24시간 숨김" : " · 한 번 지우기")
                    .append("\n").append(shortText(hit.text.isEmpty() ? "문구 없음" : hit.text));
            boolean overlap = false;
            for (Rule other : all) {
                if (other.id == rule.id || !other.enabled || !other.options.applies(n.other, minute)) continue;
                if (FilterService.match(Collections.singletonList(other), n.packageName, n.original,
                        n.visible, n.key, n.clearable) == null) continue;
                if (!overlap) conflicts++;
                overlap = true;
                details.append("\n겹침 · ").append(shortText(other.description()))
                        .append(other.snooze24h ? " · 24시간 숨김" : " · 한 번 지우기");
            }
        }
        if (matches == 0 && selected != null && warnings.length() == 0)
            warnings.append("선택한 알림이 사라졌거나 변경한 조건에 맞지 않습니다.\n");
        if (conflicts > 0) warnings.append("다른 규칙과 겹치는 알림 ").append(conflicts)
                .append("개\n자동 검사 시 24시간 숨김이 우선합니다. 지금은 이 규칙만 적용합니다.\n");
        return warnings + "현재 적용 대상 " + matches + "개 · 제외 " + skipped + "개" + details;
    }

    private static String shortText(String s) { return s.length() > 140 ? s.substring(0, 140) + "…" : s; }
}
