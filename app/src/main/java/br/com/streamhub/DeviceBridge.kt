package br.com.streamhub

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.webkit.JavascriptInterface

/**
 * Ponte com o aparelho (mesmos nomes de window.Android.*). Pode ser ligada a uma WebView com
 * addJavascriptInterface(DeviceBridge(ctx), "Android") e é usada direto pelo player.
 */
class DeviceBridge(private val ctx: Context) {

    /** Serviço ligado: apaga a tela na hora. Desligado: manda para a tela inicial do aparelho. */
    @JavascriptInterface
    fun dormirDispositivo(): Boolean {
        if (SleepAccessibilityService.isActive() && SleepAccessibilityService.lockScreen()) return true
        try {
            ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { }
        return false
    }

    @JavascriptInterface
    fun acessibilidadeAtiva(): Boolean = SleepAccessibilityService.isActive()

    /** Abre a tela de Acessibilidade do Android para você ligar o serviço "Dnet TV - Modo Sono". */
    @JavascriptInterface
    fun abrirConfiguracoesAcessibilidade() {
        try {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) { }
        }
    }
}
