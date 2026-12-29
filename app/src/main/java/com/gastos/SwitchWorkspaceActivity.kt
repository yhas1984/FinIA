package com.gastos

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ResultReceiver

/** A private hand-off process. Wait for the old Room graph to close before relaunching.
 * A receiver in the old process only ever terminates itself, never a PID from an Intent. */
class SwitchWorkspaceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = intent.extras?.getBinder("owner")
        if (token == null) return finish()
        val handler = Handler(Looper.getMainLooper())
        val done = IBinder.DeathRecipient {
            handler.post {
                if (!isFinishing) {
                    startActivity(Intent.makeRestartActivityTask(android.content.ComponentName(this, MainActivity::class.java)))
                    finish()
                }
            }
        }
        try {
            token.linkToDeath(done, 0)
            androidx.core.content.IntentCompat.getParcelableExtra(intent, "release", ResultReceiver::class.java)
                ?.send(Activity.RESULT_OK, null)
        } catch (_: android.os.RemoteException) {
            done.binderDied()
        }
    }

    companion object {
        fun reopen(activity: Activity) {
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    activity.finishAffinity()
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
            activity.startActivity(Intent(activity, SwitchWorkspaceActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                putExtras(Bundle().apply { putBinder("owner", android.os.Binder()) })
                putExtra("release", receiver)
            })
        }
    }
}
