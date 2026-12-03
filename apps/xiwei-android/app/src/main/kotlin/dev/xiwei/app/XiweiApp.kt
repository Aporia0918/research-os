package dev.xiwei.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import dev.xiwei.app.engine.Engine
import dev.xiwei.app.engine.LocalEngine
import dev.xiwei.app.engine.Reader
import dev.xiwei.app.engine.RemoteEngine
import dev.xiwei.app.ledger.Ledger
import dev.xiwei.app.ledger.LedgerDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class XiweiApp : Application() {
    val settings by lazy { Settings(this) }
    val ledger by lazy { Ledger(LedgerDb.open(this)) }
    private val local by lazy { LocalEngine() }

    val engine: Engine get() = settings.serverUrl.takeIf { it.isNotBlank() }?.let(::RemoteEngine) ?: local
    val reader get() = Reader(engine, settings)

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { local.warmUp() }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(ReviewWorker.CHANNEL, getString(R.string.review_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "review",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReviewWorker>(12, TimeUnit.HOURS).build(),
        )
    }
}
