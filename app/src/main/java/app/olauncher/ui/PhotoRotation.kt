package app.olauncher.ui

import android.content.Context
import androidx.annotation.Keep
import androidx.work.Worker
import androidx.work.WorkerParameters

@Keep
class PhotoRotation(context: Context, params: WorkerParameters) : Worker(context, params) {
    // Existing installations may still have this worker queued during the upgrade.
    override fun doWork(): Result = Result.success()
}
