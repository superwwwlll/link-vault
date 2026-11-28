package cn.linkvault

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 统一的异步互斥门控与异常收敛器。
 *
 * 消除分散在各控制器中的 `if (busy) return; busy = true; try ... catch (CancellationException) ... finally`
 * 样板代码，确保取消异常原样透传、业务异常按需脱敏并准确释放互斥状态。
 */
internal class BusyRunner(
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit
) {
    var busy by mutableStateOf(false)
        private set

    fun launch(
        errorPrefix: String = "操作失败",
        errorSuffix: String = "",
        secretToRedact: String = "",
        onBusy: (() -> Unit)? = null,
        onFinally: () -> Unit = {},
        block: suspend () -> Unit
    ): Boolean {
        if (busy) {
            onBusy?.invoke()
            return false
        }
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = Secrets.redact(e.localizedMessage, secretToRedact, "未知错误")
                onError(if (errorPrefix.isEmpty()) "$detail$errorSuffix" else "$errorPrefix：$detail$errorSuffix")
            } finally {
                busy = false
                onFinally()
            }
        }
        return true
    }

    /**
     * 排队等待当前忙碌操作收尾后再抢占执行（供 Snackbar 撤销删除等不可因并发忙碌静默丢弃的操作使用）。
     */
    fun launchAfterIdle(
        errorPrefix: String,
        onFinally: () -> Unit = {},
        beforeAcquireCheck: () -> Boolean = { true },
        block: suspend () -> Unit
    ) {
        scope.launch {
            var acquired = false
            try {
                while (busy) delay(25)
                if (!beforeAcquireCheck()) return@launch
                busy = true
                acquired = true
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("$errorPrefix：${e.localizedMessage ?: "未知错误"}")
            } finally {
                if (acquired) busy = false
                onFinally()
            }
        }
    }
}
