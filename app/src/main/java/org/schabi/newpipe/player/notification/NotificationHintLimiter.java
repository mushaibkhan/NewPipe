package org.schabi.newpipe.player.notification;

final class NotificationHintLimiter {
    private NotificationHintLimiter() {
    }

    static boolean shouldShowHint(final boolean notificationsEnabled,
                                  final boolean alreadyShownThisSession) {
        return !notificationsEnabled && !alreadyShownThisSession;
    }
}
