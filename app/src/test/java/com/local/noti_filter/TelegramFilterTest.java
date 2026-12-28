package com.local.noti_filter;

import android.service.notification.NotificationListenerService;
import com.local.noti_filter.FilterService.Action;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class TelegramFilterTest {
    private static final String TELEGRAM = "org.telegram.messenger";

    @Test public void allAppsUseTheSelectedAction() {
        assertEquals(Action.DISMISS, FilterService.actionFor(false, false, true));
        assertEquals(Action.SKIP, FilterService.actionFor(false, false, false));
        assertEquals(Action.SNOOZE, FilterService.actionFor(true, false, true));
        assertEquals(Action.SNOOZE, FilterService.actionFor(true, false, false));
    }

    private final Rule dismiss = new Rule(1, TELEGRAM, "Telegram", "배송", true);
    private final Rule hide = new Rule(2, TELEGRAM, "Telegram", "쿠폰", true, false, false,
            null, false, "결제", true);

    @Test public void mixedActionsAreScopedToEnabledMatchingRules() {
        List<Rule> rules = List.of(dismiss, hide);
        assertEquals(Action.DISMISS, FilterService.match(rules, TELEGRAM, "배송", "", null, true).action);
        assertEquals(Action.SNOOZE, FilterService.match(rules, TELEGRAM, "쿠폰", "", null, false).action);
        assertNull(FilterService.match(rules, TELEGRAM, "배송", "", null, false));
        assertNull(FilterService.match(rules, "other", "쿠폰", "", null, true));
        assertEquals(Action.DISMISS, FilterService.match(rules, TELEGRAM, "배송 쿠폰", "결제", null, true).action);
        assertEquals(Action.DISMISS, FilterService.match(List.of(hide.withEnabled(false), dismiss),
                TELEGRAM, "배송 쿠폰", "", null, true).action);
        assertTrue(hide.withEnabled(false).withEnabled(true).snooze24h);
    }

    @Test public void snoozeWinsAcrossRepresentationsAndOrder() {
        for (List<Rule> rules : List.of(List.of(dismiss, hide), List.of(hide, dismiss))) {
            assertEquals(Action.SNOOZE, FilterService.match(rules, TELEGRAM, "배송 쿠폰", "", null, true).action);
            FilterService.Match match = FilterService.match(rules, TELEGRAM, "배송", "쿠폰", null, true);
            assertEquals(Action.SNOOZE, match.action);
            assertEquals("쿠폰", match.text);
            assertFalse(match.sameAs(new FilterService.Match("쿠폰", Action.DISMISS)));
        }
    }

    @Test public void exactAndBlankSnoozesRespectTheirScope() {
        Rule exact = new Rule(3, TELEGRAM, "", "쿠폰", true, false, true, null, false, "", true);
        Rule blank = new Rule(4, TELEGRAM, "", "", true, false, true, "key", true, "", true);
        List<Rule> rules = List.of(exact, blank);
        assertEquals(Action.SNOOZE, FilterService.match(rules, TELEGRAM, "", "쿠폰", null, true).action);
        assertNull(FilterService.match(rules, TELEGRAM, "다른 내용", "쿠폰", null, true));
        assertEquals(Action.SNOOZE, FilterService.match(rules, TELEGRAM, "", "", "key", true).action);
        assertNull(FilterService.match(rules, TELEGRAM, "", "", "other", true));
    }

    @Test public void groupSummariesAreNeverTargeted() {
        for (boolean snooze : new boolean[]{false, true}) {
            assertEquals(Action.SKIP, FilterService.actionFor(snooze, true, true));
            assertEquals(Action.SKIP, FilterService.actionFor(snooze, true, false));
        }
    }

    @Test public void sameKeyNeedsANewMatchAndRespectsExceptions() {
        Rule rule = new Rule(1, TELEGRAM, "Telegram", "쿠폰", true, false, false,
                null, false, "결제");
        List<Rule> rules = Collections.singletonList(rule);
        assertEquals("쿠폰", FilterService.matchingText(rules, TELEGRAM, "쿠폰", "", "chat"));
        assertNull(FilterService.matchingText(rules, TELEGRAM, "작업 완료", "", "chat"));
        assertNull(FilterService.matchingText(rules, TELEGRAM, "쿠폰 결제", "", "chat"));
        assertNull(FilterService.matchingText(Collections.emptyList(), TELEGRAM, "쿠폰", "", "chat"));
        assertNull(FilterService.matchingText(Collections.singletonList(rule.withEnabled(false)),
                TELEGRAM, "쿠폰", "", "chat"));
    }

    @Test public void messageHistoryAloneCannotTriggerEitherAction() {
        CharSequence[] messages = {"쿠폰", "작업 완료"};
        assertArrayEquals(new CharSequence[]{"작업 완료"}, FilterService.messageFallback(messages));
        assertNull(FilterService.messageFallback(null));
    }

    @Test public void historyRequiresConfirmationOfTheRequestedAction() {
        int cancel = NotificationListenerService.REASON_LISTENER_CANCEL;
        int snooze = NotificationListenerService.REASON_SNOOZED;
        assertTrue(Action.DISMISS.confirmed(cancel));
        assertFalse(Action.DISMISS.confirmed(snooze));
        assertTrue(Action.SNOOZE.confirmed(snooze));
        assertFalse(Action.SNOOZE.confirmed(cancel));
        for (Action action : Action.values()) {
            assertFalse(action.confirmed(NotificationListenerService.REASON_CANCEL));
            assertFalse(action.confirmed(NotificationListenerService.REASON_APP_CANCEL));
        }
    }
}
