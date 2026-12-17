package br.com.streamhub

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/**
 * Serviço de acessibilidade usado só para apagar a tela (GLOBAL_ACTION_LOCK_SCREEN, Android 9+).
 * Ele não lê nada da tela: só fica disponível para o Modo Sono colocar o aparelho em repouso.
 */
class SleepAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: SleepAccessibilityService? = null

        fun isActive(): Boolean = instance != null

        /** Apaga a tela agora. Devolve false se o serviço não está ligado ou o Android é anterior ao 9. */
        fun lockScreen(): Boolean {
            val s = instance ?: return false
            if (Build.VERSION.SDK_INT < 28) return false
            return s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        }
    }
}
