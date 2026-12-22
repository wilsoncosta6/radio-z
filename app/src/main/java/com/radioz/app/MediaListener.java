package com.radioz.app;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Existe só para o Android liberar o acesso às sessões de mídia ativas
 * (MediaSessionManager.getActiveSessions). Nenhuma notificação é lida,
 * guardada ou enviada para lugar nenhum.
 */
public class MediaListener extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        // Nada a fazer: o acesso às sessões de mídia é o objetivo.
    }
}
