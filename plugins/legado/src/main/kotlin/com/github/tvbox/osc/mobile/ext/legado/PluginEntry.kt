package com.github.tvbox.osc.mobile.ext.legado

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.ui.unit.Dp
import com.github.tvbox.osc.mobile.extension.ExtensionPage
import com.github.tvbox.osc.mobile.extension.ExtensionRegistry
import com.github.tvbox.osc.mobile.extension.MobileExtension
import com.github.tvbox.osc.mobile.extension.NavTab
import com.github.tvbox.osc.mobile.extension.SettingsEntry

/**
 * Koreplay 扩展入口。包名/类名/无参构造是宿主的约定，不能改。
 * 只登记入口，页面里的网络和磁盘工作跟随页面生命周期执行。
 */
class PluginEntry : MobileExtension {

    override fun register(registry: ExtensionRegistry) {
        registry.page(
            ExtensionPage(id = MAIN_PAGE, wallpaper = false) { _ ->
                LegadoApp(bottomPadding = androidx.compose.ui.unit.Dp(0f))
            }
        )

        registry.navTab(
            NavTab(
                id = "legado.tab",
                label = "书源",
                icon = Icons.Outlined.Home,
                activeIcon = Icons.Outlined.Home,
                order = 55,
                visible = { true },
                openAtStartup = { false },
            ) { bottomPadding: Dp -> LegadoApp(bottomPadding) }
        )

        registry.settingsEntry(
            SettingsEntry(
                id = "legado.settings",
                group = "内容源",
                title = "书源阅读",
                icon = Icons.Outlined.Home,
                iconColor = androidx.compose.ui.graphics.Color(0xFF2F6FED),
                order = 10,
                value = { null },
                onClick = { navigator -> navigator.openPage(MAIN_PAGE) },
            )
        )
    }

    companion object {
        const val MAIN_PAGE = "legado.page.main"
    }
}
