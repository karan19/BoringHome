package app.olauncher.management

import android.app.admin.DevicePolicyManager
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class RuleSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val client = ApprovalClient(context)
        val policy = context.getSystemService(DevicePolicyManager::class.java)
        if (!policy.isDeviceOwnerApp(context.packageName) || !client.configured) return Result.success()
        return try {
            val rules = withContext(Dispatchers.IO) { client.call("/device/rules/").getJSONArray("apps") }
            val receipts = withContext(Dispatchers.Main) {
                val leases = ManagedLease(context)
                (0 until rules.length()).associate {
                    val pkg = rules.getJSONObject(it).getString("package")
                    pkg to leases.applyAndReport(pkg)
                }
            }
            withContext(Dispatchers.IO) {
                receipts.entries.chunked(50).forEach { batch ->
                    val states = org.json.JSONObject()
                    for ((pkg, result) in batch) states.put(pkg, result)
                    client.call("/device/policy-report/", org.json.JSONObject().put("reports", states))
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { Result.retry() }
    }

    companion object {
        fun schedule(context: Context) {
            if (!ApprovalClient(context).configured) return
            val work = WorkManager.getInstance(context)
            val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            work.enqueueUniquePeriodicWork("manager-rule-refresh", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RuleSyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build())
            work.enqueueUniqueWork("manager-rules-now", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<RuleSyncWorker>().setConstraints(online).build())
        }
    }
}
