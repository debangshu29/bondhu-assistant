package com.bondhu.assistant.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.bondhu.assistant.model.BillingCycle
import com.bondhu.assistant.model.HouseholdBillProfile
import java.util.Calendar

/**
 * v3.0 Real AlarmManager scheduler for Household Bills & Yearly Tax/Policy Reminders!
 * Actually fires notifications on the configured dueDay / dueMonth (instead of dead stored notes!).
 * Computes next-due date cleanly for MONTHLY, QUARTERLY, and YEARLY cycles (unit-testable!).
 */
object BillAlarmScheduler {

    fun computeNextDueMillis(
        bill: HouseholdBillProfile,
        nowMs: Long = System.currentTimeMillis()
    ): Long? {
        if (!bill.enabled) return null
        val day = bill.dueDay?.coerceIn(1, 28) ?: return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 9) // Calm 9:00 AM morning reminder!
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return when (bill.billingCycle) {
            BillingCycle.YEARLY -> {
                val month = (bill.dueMonth ?: return null).coerceIn(1, 12) - 1
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                if (cal.timeInMillis <= nowMs + 60_000L) cal.add(Calendar.YEAR, 1)
                cal.timeInMillis
            }
            BillingCycle.QUARTERLY -> {
                cal.set(Calendar.DAY_OF_MONTH, day)
                if (cal.timeInMillis <= nowMs + 60_000L) cal.add(Calendar.MONTH, 3)
                cal.timeInMillis
            }
            BillingCycle.MONTHLY, BillingCycle.AUTO_DEBIT -> {
                cal.set(Calendar.DAY_OF_MONTH, day)
                if (cal.timeInMillis <= nowMs + 60_000L) cal.add(Calendar.MONTH, 1)
                cal.timeInMillis
            }
            BillingCycle.AS_NEEDED -> null
        }
    }

    fun syncAll(context: Context, bills: List<HouseholdBillProfile>) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (bill in bills) {
            val reqCode = ("bill_${bill.id}").hashCode()
            val intent = Intent(context, ReminderReceiver::class.java).apply {
                putExtra(ReminderScheduler.EXTRA_REMINDER_ID, "bill_${bill.id}")
                putExtra(ReminderScheduler.EXTRA_REMINDER_TITLE, "Bill Due: ${bill.nickname}${bill.typicalAmountRs?.let { " (~₹$it)" }.orEmpty()}")
                putExtra(ReminderScheduler.EXTRA_REMINDER_CATEGORY, "BILL")
            }
            val pi = PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val nextMs = computeNextDueMillis(bill)
            if (nextMs == null) {
                alarmManager.cancel(pi)
                continue
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
                }
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMs, pi)
            }
        }
    }
}
