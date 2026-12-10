package com.notessync.app

import android.app.Application
import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import com.notessync.app.data.backup.BackupManager
import com.notessync.app.reminders.createReminderChannel
import com.notessync.app.security.ProtectionSession
import com.notessync.app.security.applock.AppLockSession
import com.notessync.app.security.applock.AppLockSettings

class NoteSyncApp : Application() {
    private var widgetFontConfiguration: String? = null
    private fun widgetFontKey(config: Configuration): String =
        "${config.fontScale}|${config.densityDpi}|${config.locales.toLanguageTags()}|" +
            if (Build.VERSION.SDK_INT >= 31) config.fontWeightAdjustment else 0

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val key = widgetFontKey(newConfig)
        if (key != widgetFontConfiguration) {
            widgetFontConfiguration = key
            // One actual font/density/locale event, no background clock or polling.
            com.notessync.app.widget.CalendarWidgetProvider.refreshAll(this, force = true)
        }
    }
    override fun onCreate() {
        super.onCreate()
        widgetFontConfiguration = widgetFontKey(resources.configuration)
        com.notessync.app.settings.SettingsRepository.get(this)
        com.notessync.app.sync.auto.AutomaticSyncRuntime.get(this)
        createReminderChannel()
        com.notessync.app.tasks.running.RunningTaskNotifications.start(this)
        com.notessync.app.widget.CompactWidgetUpdates.startIfPresent(this)
        com.notessync.app.widget.RecentNotesWidgetUpdates.startIfPresent(this)
        com.notessync.app.widget.WeeklyWidgetUpdates.startIfPresent(this)
        // Widget/notification broadcasts must not start a backup. Check only on
        // real activity sessions; leaving the app groups all editing into one copy.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) {
                if (started++ == 0) {
                    com.notessync.app.sync.auto.AutomaticSyncRuntime.get(this@NoteSyncApp).foreground(true)
                    BackupManager.requestAutoBackup(this@NoteSyncApp, afterNote = false)
                    com.notessync.app.reminders.AlarmReconciler.resumePending(this@NoteSyncApp)
                    com.notessync.app.tasks.running.RunningTaskNotifications.request(this@NoteSyncApp)
                    com.notessync.app.widget.CompactWidgetUpdates.startIfPresent(this@NoteSyncApp)
                    com.notessync.app.widget.RecentNotesWidgetUpdates.startIfPresent(this@NoteSyncApp)
                    com.notessync.app.widget.WeeklyWidgetUpdates.startIfPresent(this@NoteSyncApp)
                    com.notessync.app.widget.WidgetDayBoundary.schedule(this@NoteSyncApp)
                }
            }
            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) com.notessync.app.sync.auto.AutomaticSyncRuntime.existing(this@NoteSyncApp)?.foreground(false)
                if (started == 0 && !activity.isChangingConfigurations) {
                    AppLockSession.lock()
                    if (AppLockSettings.get(this@NoteSyncApp).enabled.value) ProtectionSession.lockAll()
                    BackupManager.requestAutoBackup(this@NoteSyncApp, afterNote = true)
                }
            }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
