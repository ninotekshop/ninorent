package com.ninotek.ninorent.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ninotek.ninorent.utils.NewOrderNotifier
import com.ninotek.ninorent.utils.OverdueNotifier
import java.util.concurrent.TimeUnit

@Composable
actual fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

class OverdueCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        OverdueNotifier.runInBackground(applicationContext)
        val prefs = applicationContext.openPrefs(OverdueNotifier.PREFS_NAME)
        val storeId = prefs.getString(OverdueNotifier.KEY_STORE_ID, null).orEmpty()
        NewOrderNotifier.check(applicationContext, prefs, storeId)
        Result.success()
    } catch (e: Exception) {
        Result.retry()
    }
}

actual fun scheduleOverdueChecks(context: PlatformContext) {
    val request = PeriodicWorkRequestBuilder<OverdueCheckWorker>(15, TimeUnit.MINUTES).build()
    WorkManager.getInstance(context.applicationContext)
        .enqueueUniquePeriodicWork("ninorent_overdue_check", ExistingPeriodicWorkPolicy.UPDATE, request)
}
