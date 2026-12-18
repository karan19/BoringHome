package app.olauncher.management

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.security.MessageDigest

internal class ManagerRecovery(private val context: Context) {
    private val enrollment = context.getSharedPreferences("boring_enrollment", Context.MODE_PRIVATE)
    private fun matches(code: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256").digest(code.trim().toByteArray())
            .joinToString("") { "%02x".format(it) }
        val expected = enrollment.getString("recovery_digest", "").orEmpty()
        return MessageDigest.isEqual(expected.toByteArray(), digest.toByteArray())
    }

    fun authorizeChange(change: String, apply: () -> Unit): AlertDialog {
        val input = EditText(context).apply {
            setSingleLine(true)
            hint = "Admin code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val prompt = AlertDialog.Builder(context).setTitle(change).setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Confirm change", null).show()
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (matches(input.text.toString())) {
                prompt.dismiss()
                apply()
            } else input.error = "Admin code did not match"
        }
        return prompt
    }

    fun prompt(): AlertDialog {
        val input = EditText(context).apply {
            hint = "Manager recovery code"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val clock = java.util.Calendar.getInstance()
        val question = app.olauncher.data.ReleaseTimeQuestion(
            clock.get(java.util.Calendar.HOUR_OF_DAY), clock.get(java.util.Calendar.MINUTE))
        val answer = EditText(context).apply {
            hint = "24-hour time (HH:mm)"
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        }
        val fields = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, 0)
            addView(input)
            addView(android.widget.TextView(context).apply {
                text = "If the time is ${question.displayedTime}, what time was it 95 minutes earlier?"
            })
            addView(answer)
        }
        val scroll = android.widget.ScrollView(context).apply { addView(fields) }
        val prompt = AlertDialog.Builder(context).setTitle("Release managed phone?")
            .setMessage("This releases Boring Home’s policies, restores managed apps, and allows launcher removal. Use the recovery code kept by the manager.")
            .setView(scroll).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Release device", null).show()
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!matches(input.text.toString())) {
                input.error = "Recovery code did not match"
            } else if (!question.accepts(answer.text.toString())) {
                answer.error = "Subtract one hour and 35 minutes"
            } else {
                try {
                    release()
                    prompt.dismiss()
                    Toast.makeText(context,"Device released. Choose your Home app in Settings.",Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                    input.error = "Android could not release the device. Keep the recovery code and retry."
                }
            }
        }
        return prompt
    }

    @Suppress("DEPRECATION")
    private fun release() {
        val policy = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, BoringDeviceAdmin::class.java)
        check(policy.isDeviceOwnerApp(context.packageName))
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val navigation = ManagedNavigation(context)
            if (navigation.available) {
                check(enrollment.edit().putBoolean("releasing_navigation", true).commit())
                navigation.clear()
            }
        }
        val leases = ManagedLease(context)
        for (pkg in leases.tracked()) {
            check(leases.releaseRule(pkg))
        }
        SharedViewLimit(context).release()
        policy.setUninstallBlocked(admin, context.packageName, false)
        policy.clearPackagePersistentPreferredActivities(admin, context.packageName)
        policy.clearDeviceOwnerApp(context.packageName)
        check(!policy.isDeviceOwnerApp(context.packageName))
        enrollment.edit().clear().commit()
        context.getSharedPreferences("managed_requests",0).edit().clear().commit()
        context.createDeviceProtectedStorageContext().getSharedPreferences("managed_lease",0).edit().clear().commit()
    }
}
