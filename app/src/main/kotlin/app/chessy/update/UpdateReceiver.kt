package app.chessy.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.chessy.AppGraph

/** 安装会话的结果：要用户确认时拉起系统安装界面；失败时告诉 AppUpdater。 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val updater = AppGraph.updater(context)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    updater.onInstallFinished(false, "系统没给出安装确认界面")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> updater.onInstallFinished(true, null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.onInstallFinished(false, "已取消")
            else -> updater.onInstallFinished(false, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
