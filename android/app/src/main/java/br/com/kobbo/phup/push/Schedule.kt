package br.com.kobbo.phup.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import br.com.kobbo.phup.PhupApp
import br.com.kobbo.phup.data.AccountState
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Acorda o app na hora de enviar as mensagens agendadas. Só este aparelho consegue cifrá-las,
 * então o servidor não tem como mandar no lugar dele.
 */
object Schedule {
    private const val JOB = 1

    /** `null` desliga. */
    fun set(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ScheduleReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        when {
            at == null -> alarms.cancel(intent)
            at <= System.currentTimeMillis() -> Unit // já está sendo enviada
            isExact(context) -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    /** Do Android 12 em diante, a pessoa precisa liberar os alarmes exatos. Sem isso, a mensagem pode atrasar. */
    fun isExact(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun askForExact(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
    }

    /** Sem rede na hora marcada: o Android chama de novo quando ela voltar. */
    fun retryWithNetwork(context: Context) {
        val job = JobInfo.Builder(JOB, ComponentName(context, ScheduleJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(job)
    }

    /** Envia o que já venceu. `false` se algo ainda não saiu. */
    suspend fun deliver(app: PhupApp): Boolean {
        val account = app.accounts?.state?.value as? AccountState.Ready ?: return true
        return withTimeoutOrNull(25_000) {
            try {
                account.repository.deliverScheduled()
            } catch (_: IOException) {
                false
            }
        } ?: false
    }
}

/** Chamado pelo alarme e também depois de ligar o aparelho ou atualizar o app, que apagam os alarmes. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Criar o app já marca o próximo alarme.
        val app = context.applicationContext as PhupApp
        val pending = goAsync()
        app.scope.launch {
            try {
                if (!Schedule.deliver(app)) Schedule.retryWithNetwork(app)
            } finally {
                pending.finish()
            }
        }
    }
}

class ScheduleJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as PhupApp
        work = app.scope.launch { jobFinished(params, !Schedule.deliver(app)) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
