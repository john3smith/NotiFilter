package com.local.noti_filter;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProtectionTest {
    private static Rule sample(boolean any) {
        return new Rule(1, "sample", "택배 앱", "배송;쿠폰", true, false, false, null,
                false, "지연", true, new RuleOptions(any));
    }

    @Test public void legacyScheduleValidationRejectsInvalidBounds() {
        assertTrue(RuleOptions.validLegacySchedule(-1, -1));
        assertTrue(RuleOptions.validLegacySchedule(1320, 420));
        assertTrue(RuleOptions.validLegacySchedule(540, 600));
        assertFalse(RuleOptions.validLegacySchedule(0, 0));
        assertFalse(RuleOptions.validLegacySchedule(0, 1440));
        assertFalse(RuleOptions.validLegacySchedule(-1, 100));
        assertFalse(RuleOptions.DEFAULT.any);
    }

    @Test public void anyAndExceptionsSurviveToggles() {
        Rule any = sample(true).withEnabled(false).withEnabled(true);
        assertTrue(any.options.any);
        assertTrue(RuleMatcher.matches(Collections.singletonList(any), "sample", "쿠 폰"));
        assertFalse(RuleMatcher.matches(Collections.singletonList(any), "sample", "배송지연"));
        assertFalse(RuleMatcher.matches(Collections.singletonList(sample(false)), "sample", "배송"));
    }

    @Test public void globalProtectionPrecedesAllMatches() {
        List<Rule> rules = Arrays.asList(sample(true), new Rule(2, "", "", "배송", true));
        assertNull(FilterService.evaluate(rules, "sample", "배송", "결 제", "k", true, "VIP;결제"));
        assertNull(FilterService.evaluate(rules, "sample", "배송 vIp", "", "k", true, "결제\nVIP"));
        assertEquals(FilterService.Action.SNOOZE,
                FilterService.evaluate(rules, "sample", "배송", "", "k", true, "").action);
        assertEquals(FilterService.Action.DISMISS,
                FilterService.evaluate(Collections.singletonList(new Rule(2, "", "", "배송", true)),
                        "sample", "배송", "", "k", true, "").action);
    }

    @Test public void conversationIgnoresOlderPromotions() {
        String body = FilterService.conversationText("대화", new String[]{"쿠폰", "완료"});
        assertEquals("대화\n완료", body);
        assertFalse(RuleMatcher.matches(Collections.singletonList(sample(true)), "sample", body));
    }

    @Test public void successiveRequestsAreConfirmedIndependently() {
        PendingRemovals<Long> pending = new PendingRemovals<>(10, 30000, value -> value);
        String first = FilterService.requestKey("same", 101);
        String next = FilterService.requestKey("same", 102);
        assertTrue(pending.offer(first, () -> 1L, 1));
        assertTrue(pending.offer(next, () -> 2L, 2));
        assertEquals(Long.valueOf(1), pending.remove(first));
        assertEquals(Long.valueOf(2), pending.remove(next));
        assertNull(pending.remove(next));
    }

    @Test public void previewDeduplicatesAndWarnsAboutOverlap() {
        Rule r = sample(true);
        FilterService.ActiveNotification n = item(false, true), visible = item(true, true);
        String report = RulePreview.describe(r, Arrays.asList(r, new Rule(2, "", "", "배송", true)),
                Arrays.asList(n, visible), null, "");
        assertTrue(report.contains("적용 대상 1개"));
        assertTrue(report.contains("겹치는 알림 1개"));
        assertTrue(RulePreview.contains(r, "택배앱"));
        assertTrue(RulePreview.contains(r, "지 연"));
        assertFalse(RulePreview.contains(r, "반품"));
    }

    @Test public void similarRulesWarnEvenWithoutNotifications() {
        Rule r = sample(true);
        String report = RulePreview.describe(r, Arrays.asList(r, new Rule(2, "", "", "배송; 쿠폰", true)),
                Collections.emptyList(), null, "");
        assertTrue(report.contains("같은 문구"));
    }

    @Test public void previewExplainsUnusableSelection() {
        FilterService.ActiveNotification n = item(true, false);
        Rule r = new Rule(3, "sample", "", "숨김", true, false, true);
        String report = RulePreview.describe(r, Collections.singletonList(r), Collections.singletonList(n),
                n, "배송");
        assertTrue(report.contains("정확히 일치"));
        assertTrue(report.contains("고정"));
        assertTrue(report.contains("공통 예외"));
    }

    private static FilterService.ActiveNotification item(boolean visible, boolean clearable) {
        return new FilterService.ActiveNotification("sample","앱","배송","숨김",12,"key",clearable,false,visible);
    }
}
