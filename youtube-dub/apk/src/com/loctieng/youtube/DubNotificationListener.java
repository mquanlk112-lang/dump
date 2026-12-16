package com.loctieng.youtube;

import android.content.ComponentName;
import android.os.Build;
import android.service.notification.NotificationListenerService;

/**
 * Chỉ cần được người dùng cấp quyền "Truy cập thông báo" để ứng dụng đọc MediaSession của YouTube
 * (tiêu đề, thời lượng, trạng thái phát, vị trí video) qua MediaSessionManager.getActiveSessions().
 */
public class DubNotificationListener extends NotificationListenerService {
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                requestRebind(new ComponentName(this, DubNotificationListener.class));
            } catch (Exception ignored) {
            }
        }
    }
}
