package com.mobileharness.code.runtime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.mobileharness.code.MainActivity
import com.mobileharness.code.R
import com.mobileharness.code.ui.AppStrings

internal object RuntimeTaskController {
    @Volatile var stopAction: (() -> Unit)? = null

    fun requestStop() {
        stopAction?.invoke()
    }
}

class RuntimeExecutionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    // Resolved lazily: string resources are not reachable before the Service is attached.
    private var projectNameOverride: String? = null
    private var notificationTitleOverride: String? = null
    private val projectName: String
        get() = projectNameOverride ?: AppStrings.get(this, R.string.rt_exec_default_project)
    private val notificationTitle: String
        get() = notificationTitleOverride ?: AppStrings.get(this, R.string.rt_exec_default_title)
    private var canStop: Boolean = true
    private var taskRunning: Boolean = false
    private val wakeLockHandler = Handler(Looper.getMainLooper())

    /**
     * Wall-clock budget for keeping the CPU awake, tracked across refreshes. Kept as a pure object
     * so the bound can be unit-tested instead of only being exercised by a multi-hour session.
     */
    private val wakeBudget = WakeLockBudget()

    /**
     * Keeps the Wi-Fi radio awake while a task runs, so a phone that powers Wi-Fi down with the
     * screen off does not cut a long agent stream or a dependency download in half. Scoped to the
     * task rather than to the wake-lock refresh, and released on every terminal path below; the
     * lifecycle itself lives in [WifiLockGuard] so it can be tested without a device.
     */
    private val wifiGuard = WifiLockGuard(
        acquireLock = { acquirePlatformWifiLock() },
        releaseLock = { releasePlatformWifiLock() },
    )

    /** `SystemClock.elapsedRealtime()` when the current hold began, or 0 when none is held. */
    private var wakeLockHeldSince: Long = 0L
    private var wakeLockExhausted: Boolean = false

    /**
     * Re-acquires the PARTIAL_WAKE_LOCK before the 90-minute timer can expire. Android releases a
     * wakelock after its requested timeout even while the service is alive, so a single long build
     * or agent turn would otherwise lose CPU wakefulness mid-flight.
     *
     * The refresh is *bounded*: a task may hold the CPU awake for at most
     * [WakeLockBudget.DEFAULT_MAX_TASK_MS] in total. Past that point the lock is released for
     * good and the user is told, because an unbounded wake lock plus a Gradle build is exactly the
     * combination that lets a phone heat itself into thermal shutdown. The task itself is never
     * killed here — interrupting a build mid-write is worse than letting Android throttle it — so
     * the only consequence is that the CPU may doze between steps.
     */
    private val wakeLockRefresh = object : Runnable {
        override fun run() {
            if (!taskRunning) return
            if (wakeBudget.isExhausted) {
                exhaustWakeLockBudget()
                return
            }
            releaseWakeLock()
            acquireWakeLock()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_PROJECT_NAME)?.takeIf(String::isNotBlank)?.let { projectNameOverride = it }
        intent?.getStringExtra(EXTRA_TITLE)?.takeIf(String::isNotBlank)?.let { notificationTitleOverride = it }
        if (intent?.hasExtra(EXTRA_CAN_STOP) == true) canStop = intent.getBooleanExtra(EXTRA_CAN_STOP, true)
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> {
                RuntimeTaskController.requestStop()
                getSystemService(NotificationManager::class.java).notify(
                    RUNNING_NOTIFICATION_ID,
                    runningNotification(AppStrings.get(this, R.string.rt_exec_stopping), includeStop = false),
                )
            }
            ACTION_PROGRESS -> {
                // Live step updates only matter while a task is actually running.
                if (!taskRunning) return START_NOT_STICKY
                val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf { it.isNotBlank() }
                    ?: AppStrings.get(this, R.string.rt_exec_working_in, projectName)
                getSystemService(NotificationManager::class.java).notify(
                    RUNNING_NOTIFICATION_ID,
                    runningNotification(detail, includeStop = canStop),
                )
            }
            ACTION_COMPLETE -> finishTask(
                title = AppStrings.get(this, R.string.rt_exec_task_completed),
                detail = intent?.getStringExtra(EXTRA_DETAIL) ?: AppStrings.get(this, R.string.rt_exec_finished_in, projectName),
                failed = false,
            )
            ACTION_FAILED -> finishTask(
                title = AppStrings.get(this, R.string.rt_exec_task_attention),
                detail = intent?.getStringExtra(EXTRA_DETAIL) ?: AppStrings.get(this, R.string.rt_exec_could_not_finish),
                failed = true,
            )
            ACTION_CANCELLED -> {
                taskRunning = false
                releaseWakeLock()
                wifiGuard.release()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> {
                taskRunning = true
                // A fresh task starts with a fresh wake budget; an already-held lock keeps its
                // accounting so a superseded task cannot silently reset the limit.
                if (wakeLock?.isHeld != true) {
                    wakeBudget.reset()
                    wakeLockHeldSince = 0L
                    wakeLockExhausted = false
                }
                val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf(String::isNotBlank)
                    ?: AppStrings.get(this, R.string.rt_exec_working_in, projectName)
                startForeground(
                    RUNNING_NOTIFICATION_ID,
                    runningNotification(detail, includeStop = canStop),
                )
                acquireWakeLock()
                // Held for as long as the task runs; a refusal (no Wi-Fi radio) is not fatal.
                wifiGuard.acquire()
            }
        }
        return START_NOT_STICKY
    }

    private fun runningNotification(detail: String, includeStop: Boolean): android.app.Notification {
        val builder = NotificationCompat.Builder(this, RUNNING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notificationTitle)
            .setContentText(detail)
            .setContentIntent(openAppIntent())
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (includeStop) {
            val stopIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, RuntimeExecutionService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, AppStrings.get(this, R.string.rt_exec_stop_task), stopIntent)
        }
        return builder.build()
    }

    private fun finishTask(title: String, detail: String, failed: Boolean) {
        taskRunning = false
        releaseWakeLock()
        wifiGuard.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        val notification = NotificationCompat.Builder(this, RESULT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(if (failed) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        getSystemService(NotificationManager::class.java).notify(RESULT_NOTIFICATION_ID, notification)
        stopSelf()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        // Never request more than the remaining budget, so the last hold cannot overshoot it.
        val holdMs = wakeBudget.nextHoldMs()
        if (holdMs <= 0L) {
            exhaustWakeLockBudget()
            return
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "com.mobileharness.code:active-coding-task")
            .apply {
                setReferenceCounted(false)
                acquire(holdMs)
            }
        wakeLockHeldSince = SystemClock.elapsedRealtime()
        wakeLockHandler.removeCallbacks(wakeLockRefresh)
        wakeLockHandler.postDelayed(wakeLockRefresh, wakeBudget.refreshDelayMs(holdMs))
    }

    private fun releaseWakeLock() {
        wakeLockHandler.removeCallbacks(wakeLockRefresh)
        val held = wakeLock
        if (held != null && held.isHeld) {
            if (wakeLockHeldSince > 0L) {
                wakeBudget.recordHeld(SystemClock.elapsedRealtime() - wakeLockHeldSince)
            }
            held.release()
        }
        wakeLockHeldSince = 0L
        wakeLock = null
    }

    /**
     * Requests the platform Wi-Fi lock. Returns false instead of throwing when the phone has no Wi-Fi
     * radio (null [WifiManager]) or the platform refuses the lock, so a task on an Ethernet-only or
     * restricted device still runs — it simply runs without the radio protection.
     */
    private fun acquirePlatformWifiLock(): Boolean {
        if (wifiLock?.isHeld == true) return true
        return runCatching {
            val wifi = getSystemService(WifiManager::class.java) ?: return@runCatching false
            val lock = wifi.createWifiLock(
                WifiLockPolicy.modeForSdk(Build.VERSION.SDK_INT),
                WifiLockPolicy.TAG,
            ) ?: return@runCatching false
            lock.setReferenceCounted(false)
            lock.acquire()
            wifiLock = lock
            true
        }.getOrDefault(false)
    }

    /** Releases the platform Wi-Fi lock. The field is cleared first so a throwing release cannot leak. */
    private fun releasePlatformWifiLock() {
        val held = wifiLock ?: return
        wifiLock = null
        if (held.isHeld) held.release()
    }

    /**
     * Gives up the CPU wakefulness once the per-task budget is spent. The task keeps running and is
     * told nothing; the user gets a notification instead of a silently degraded task.
     */
    private fun exhaustWakeLockBudget() {
        releaseWakeLock()
        // The CPU is allowed to doze from here on, so holding the radio awake would only drain the
        // battery: there is no useful work left to keep the network ready for.
        wifiGuard.release()
        wakeBudget.spendAll()
        if (wakeLockExhausted) return
        wakeLockExhausted = true
        runCatching {
            getSystemService(NotificationManager::class.java).notify(
                RUNNING_NOTIFICATION_ID,
                runningNotification(
                    AppStrings.get(this, R.string.rt_exec_wake_budget_exhausted),
                    includeStop = canStop,
                ),
            )
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        wifiGuard.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.mobileharness.code.START_RUNTIME"
        const val ACTION_STOP = "com.mobileharness.code.STOP_RUNTIME"
        const val ACTION_PROGRESS = "com.mobileharness.code.PROGRESS_RUNTIME"
        const val ACTION_COMPLETE = "com.mobileharness.code.COMPLETE_RUNTIME"
        const val ACTION_FAILED = "com.mobileharness.code.FAIL_RUNTIME"
        const val ACTION_CANCELLED = "com.mobileharness.code.CANCEL_RUNTIME"
        const val EXTRA_PROJECT_NAME = "project_name"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CAN_STOP = "can_stop"

        private const val RUNNING_CHANNEL_ID = "runtime"
        private const val RESULT_CHANNEL_ID = "task-results"
        private const val RUNNING_NOTIFICATION_ID = 41
        private const val RESULT_NOTIFICATION_ID = 42

        fun ensureNotificationChannels(context: android.content.Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    RUNNING_CHANNEL_ID,
                    AppStrings.get(context, R.string.rt_exec_channel_running),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = AppStrings.get(context, R.string.rt_exec_channel_running_description)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    RESULT_CHANNEL_ID,
                    AppStrings.get(context, R.string.rt_exec_channel_results),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = AppStrings.get(context, R.string.rt_exec_channel_results_description)
                },
            )
        }
    }
}
