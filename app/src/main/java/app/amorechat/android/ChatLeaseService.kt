package app.amorechat.android

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

/** Only for an already user-started generation; never starts a model call or restarts after kill. */
class ChatLeaseService : Service() {
    private val handler=Handler(Looper.getMainLooper())
    private val expiry=Runnable { cancelCurrent?.invoke();stopSelf() }
    override fun onCreate() { super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL,"正在生成回复",NotificationManager.IMPORTANCE_LOW))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop") { cancelCurrent?.invoke();stopSelf();return START_NOT_STICKY }
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,1,Intent(this,ChatLeaseService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("AmoreChat · 正在生成").setContentText("短时后台接收；可随时停止。聊天内容不出现在通知中。")
            .setContentIntent(open).setOngoing(true).setSilent(true).addAction(android.R.drawable.ic_menu_close_clear_cancel,"停止",stop).build()
        startForeground(19,notification)
        handler.removeCallbacks(expiry);handler.postDelayed(expiry,180_000)
        return START_NOT_STICKY
    }
    override fun onDestroy() { handler.removeCallbacks(expiry);super.onDestroy() }
    override fun onBind(intent:Intent?):IBinder?=null
    companion object {
        private const val CHANNEL="amore-generation"
        private var cancelCurrent:(()->Unit)?=null
        fun begin(context:Context,stop:()->Unit) {
            cancelCurrent=stop
            try { context.startForegroundService(Intent(context,ChatLeaseService::class.java)) }catch(_:Exception) { cancelCurrent=null }
        }
        fun end(context:Context) { cancelCurrent=null;context.stopService(Intent(context,ChatLeaseService::class.java)) }
    }
}
