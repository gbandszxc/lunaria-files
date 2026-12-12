package com.github.gbandszxc.lunariafiles.playback

import android.app.ActivityManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.github.gbandszxc.lunariafiles.R
import com.github.gbandszxc.lunariafiles.data.persistence.AudioSleepAction

/** 只声明强制锁屏。用户在定时面板明确选择息屏时才跳转到系统的管理员确认页。 */
class SleepTimerAdmin : DeviceAdminReceiver()

internal fun Context.canTurnScreenOff(): Boolean =
    getSystemService(DevicePolicyManager::class.java)?.isAdminActive(ComponentName(this, SleepTimerAdmin::class.java)) == true

internal fun Context.screenOffPermissionIntent(): Intent =
    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this, SleepTimerAdmin::class.java))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.sleep_screen_off_description))

internal fun Context.finishListening(action: AudioSleepAction) {
    if (action == AudioSleepAction.ScreenOff) {
        runCatching {
            if (canTurnScreenOff()) getSystemService(DevicePolicyManager::class.java)?.lockNow()
        }
    }
    getSystemService(ActivityManager::class.java)?.appTasks?.forEach { task ->
        runCatching { task.finishAndRemoveTask() }
    }
}
