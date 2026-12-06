package com.local.noti_filter;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class RobustnessTest {
    @Test public void nextIdNeverCollidesWithinTheSameMillisecond() {
        List<Rule> rules = new ArrayList<>();
        long now = 1_000L;
        for (int i = 0; i < 5; i++) {
            long id = RuleStore.nextId(rules, now);
            for (Rule existing : rules) assertNotEquals(existing.id, id);
            rules.add(new Rule(id, "", "", "문구" + i, true));
        }
        assertEquals(1_004L, rules.get(4).id);
        // Ids from a clock that later moved backwards are still skipped.
        assertEquals(1_005L, RuleStore.nextId(rules, 10L));
        assertEquals(50L, RuleStore.nextId(new ArrayList<>(), 50L));
    }

    @Test public void crlfDuplicatesAreCollapsedLikeLf() {
        String text = FilterService.extractText("제목", null, "본문\r\n둘째 줄", "본문\n둘째 줄",
                null, null, null);
        assertEquals("제목\n본문\n둘째 줄", text);
        assertEquals("a\nb", FilterService.extractText("a\rb", null, null, null, null, null, null));
    }

    @Test public void messagingStyleTextIsUsedOnlyWithoutABody() {
        CharSequence[] messages = {"민수: 광고 쿠폰 도착", "민수: 확인해 주세요"};
        assertEquals("단체방\n민수: 광고 쿠폰 도착\n민수: 확인해 주세요",
                FilterService.extractText("단체방", null, null, null, null, null, null, messages));
        // With a body present the extracted text (and exact rules saved from it) is unchanged.
        assertEquals("단체방\n최근 메시지",
                FilterService.extractText("단체방", null, "최근 메시지", null, null, null, null, messages));
        List<Rule> rules = Arrays.asList(new Rule(1, "chat", "", "광고;쿠폰", true));
        String text = FilterService.extractText("단체방", null, null, null, null, null, null, messages);
        assertEquals(text, FilterService.matchingText(rules, "chat", text, ""));
    }
}
