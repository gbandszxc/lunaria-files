package com.github.gbandszxc.lunariafiles.plugins.browser

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 管理电视桌面独立启动入口 `LunariaBrowserLauncher` activity-alias 的启用与停用状态。
 */
internal object BrowserLauncherAlias {
    private const val ALIAS_CLASS_NAME = "com.github.gbandszxc.lunariafiles.LunariaBrowserLauncher"

    private fun componentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, ALIAS_CLASS_NAME)

    /**
     * 查询桌面独立浏览器图标当前是否已启用。
     */
    fun isEnabled(context: Context): Boolean =
        context.applicationContext.packageManager.getComponentEnabledSetting(componentName(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /**
     * 更新桌面独立浏览器图标的启用状态，避免无谓杀死应用进程。
     */
    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val pm = appContext.packageManager
        val component = componentName(appContext)
        val desiredState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        val currentState = pm.getComponentEnabledSetting(component)
        if (currentState == desiredState) return
        if (!enabled && currentState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return
        runCatching {
            pm.setComponentEnabledSetting(component, desiredState, PackageManager.DONT_KILL_APP)
        }
    }

    /**
     * 仅当浏览器插件启用且用户开启“在电视桌面显示独立图标”时启用入口，其余情况一律停用。
     */
    fun sync(context: Context, pluginEnabled: Boolean, showLauncherIcon: Boolean) {
        setEnabled(context, pluginEnabled && showLauncherIcon)
    }
}
