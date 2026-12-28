package com.local.noti_filter;

import android.service.notification.NotificationListenerService;
import com.local.noti_filter.FilterService.Action;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class TelegramFilterTest {
    private static final String TELEGRAM = "org.telegram.messenger";

    @Test public void telegramNeverSnoozesOrClearsOtherChats() {
        for (String pkg : new String[]{TELEGRAM, TELEGRAM + ".web", TELEGRAM + ".beta",
                "org.thunderdog.challegram"}) {
            assertEquals(Action.DISMISS, FilterService.actionFor(pkg, false, true));
            assertEquals(Action.SKIP, FilterService.actionFor(pkg, true, true));
            assertEquals(Action.SKIP, FilterService.actionFor(pkg, false, false));
            assertEquals(Action.SKIP, FilterService.actionFor(pkg, true, false));
        }
        assertEquals(Action.SNOOZE, FilterService.actionFor(TELEGRAM + ".other", false, true));
        assertEquals(Action.SNOOZE, FilterService.actionFor("other", true, false));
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

    @Test public void messageHistoryAloneCannotTriggerDismissal() {
        CharSequence[] messages = {"쿠폰", "작업 완료"};
        assertArrayEquals(new CharSequence[]{"작업 완료"}, FilterService.messageFallback(Action.DISMISS, messages));
        assertSame(messages, FilterService.messageFallback(Action.SNOOZE, messages));
        assertNull(FilterService.messageFallback(Action.DISMISS, null));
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
