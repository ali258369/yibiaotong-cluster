package com.yibiaotong.cluster.service

import android.service.notification.NotificationListenerService

/**
 * 只为拿「通知使用权」这一张门票：有了它，MediaSessionManager.getActiveSessions() 才允许我们
 * 读到正在播放的歌名/歌手/进度。本服务本身不读、不上传、不保存任何通知内容。
 */
class MusicListener : NotificationListenerService()
