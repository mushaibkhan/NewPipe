package org.schabi.newpipe.player.notification;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationHintLimiterTest {

    @Test
    public void testDoesNotShowWhenNotificationsEnabled() {
        assertFalse(NotificationHintLimiter.shouldShowHint(true, false));
        assertFalse(NotificationHintLimiter.shouldShowHint(true, true));
    }

    @Test
    public void testShowsOnceWhenNotificationsDisabled() {
        assertTrue(NotificationHintLimiter.shouldShowHint(false, false));
        assertFalse(NotificationHintLimiter.shouldShowHint(false, true));
    }
}
