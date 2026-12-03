package dev.xiwei.app

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** 每 12 小时看一次：有前提到了 FSRS 排的复测时间（预测保持率跌到 90%）就提醒一条。 */
class ReviewWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as XiweiApp
        val due = app.ledger.dueCount(System.currentTimeMillis())
        if (due == 0) return Result.success()
        val open =
            PendingIntent.getActivity(
                app,
                0,
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val note =
            NotificationCompat
                .Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("有 $due 个前提该复测了")
                .setContentText("换一道新变式，看看还会不会漏看")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        app.getSystemService(NotificationManager::class.java).notify(1, note)
        return Result.success()
    }

    companion object {
        const val CHANNEL = "review"
    }
}
