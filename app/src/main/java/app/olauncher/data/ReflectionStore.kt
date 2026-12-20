package app.olauncher.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray

internal class ReflectionStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("local_reflections", Context.MODE_PRIVATE)
    private fun today() = dayStarts(System.currentTimeMillis(), 0).first()
    private fun visible() = PhoneInactivity(context).let { it.interactive && !it.locked }

    private fun load(): ReflectionHistory {
        val array = JSONArray(prefs.getString("entries", "[]"))
        return ReflectionHistory(List(minOf(30,array.length())) { i ->
            val entry = array.getJSONArray(i)
            Reflection(entry.getLong(0),entry.getString(1),entry.getString(2),entry.getString(3),entry.getString(4))
        })
    }

    private fun save(history: ReflectionHistory): Boolean {
        val array = JSONArray()
        for (item in history.recent) {
            array.put(JSONArray().put(item.day).put(item.observation).put(item.action).put(item.society).put(item.projection))
        }
        return prefs.edit().putString("entries",array.toString()).putLong("day",history.recent.first().day)
            .remove("retry").commit()
    }

    suspend fun refresh() {
        if (prefs.getLong("day",0) == today() || prefs.getLong("retry",0) > System.currentTimeMillis() ||
            mutex.isLocked || !visible()) return
        read(automatic = true)
    }

    data class Result(val item: Reflection?, val message: String? = null, val download: Boolean = false)

    suspend fun read(fresh: Boolean = false, fetch: Boolean = false, automatic: Boolean = false): Result =
        mutex.withLock {
            val day = today()
            var current: Reflection? = null
            fun failed(reason: String, download: Boolean = false): Result {
                if (current == null) prefs.edit().putLong("retry",System.currentTimeMillis()+15*MONK_MINUTE).apply()
                Log.i("BoringReflection","Deferred · $reason")
                return Result(current,reason,download)
            }
            try {
                val history = withContext(Dispatchers.IO) { load() }
                current = history.current(day)
                if (current != null && !fresh) return@withLock Result(current)
                if (!visible()) return@withLock Result(current,"Unlock to generate a reflection.")
                val (digest,chunks) = withContext(Dispatchers.IO) {
                    UsageHistory.load(context, includeVisits = true)?.let { days ->
                        val pm = context.packageManager
                        val paths = visitChunks(days.first().unlockEvents) { pkg ->
                            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString() }.getOrNull()
                        }
                        UsageDigest(BehaviorMemory(context).read(days)) to paths
                    }
                } ?: return@withLock failed("Check Usage Access and try again.")
                val evidence = visitEvidence(chunks) { segment ->
                    if (visible() && today() == day) NanoCoach.reflect(segment, fetch) else null
                } ?: return@withLock failed("Nano couldn’t finish reading today’s activity. Try again later.",
                    NanoCoach.status == "Download available")
                repeat(3) { attempt ->
                    if (!visible() || today() != day) return@withLock Result(current,"Reopen to try again.")
                    val raw = NanoCoach.reflect(digest.prompt(history.recent,attempt,evidence),fetch && attempt == 0)
                        ?: return@withLock failed("Nano couldn’t finish. Try again later.",NanoCoach.status == "Download available")
                    currentCoroutineContext().ensureActive()
                    val candidate = digest.candidate(raw) ?: return@repeat
                    val updated = history.accept(candidate) ?: return@repeat
                    if (!visible() || today() != day || candidate.day != day) return@withLock Result(current,"Reopen to try again.")
                    if (!withContext(Dispatchers.IO) { save(updated) }) return@withLock failed("Couldn’t save the reflection.")
                    val source = if (automatic) "Daily reflection" else "Reflection"
                    Log.i("BoringReflection","$source saved · ordered visits included=${chunks.isNotEmpty()}")
                    return@withLock Result(candidate)
                }
                failed("Nano couldn’t find a fresh perspective. Try again later.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed("Reflection unavailable. Try again later.")
            }
        }

    private companion object { val mutex = Mutex() }
}
