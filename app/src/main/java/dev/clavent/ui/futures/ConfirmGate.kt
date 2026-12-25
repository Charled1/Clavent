package dev.clavent.ui.futures

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import dev.clavent.R
import dev.clavent.futures.ConfirmedTap
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

object ConfirmGate {
    /** [confirmCode] when there is no activity to show the prompt on. */
    const val NO_ACTIVITY = -100

    /** [confirmCode] when the prompt could not be built or shown. */
    const val PROMPT_FAILED = -101

    /** [confirmCode] when the prompt never answered (seen on some HyperOS builds); the switch must not wait forever. */
    const val TIMEOUT = -102

    private const val PROMPT_TIMEOUT_MS = 90_000L

    suspend fun confirm(
        activity: ComponentActivity,
        title: String,
        detail: String? = null,
    ): Boolean = confirmCode(activity, title, detail) == null

    /** null when the user confirmed; otherwise BiometricPrompt's error code (e.g. 10 cancelled), [PROMPT_FAILED] or [TIMEOUT]. */
    suspend fun confirmCode(
        activity: ComponentActivity,
        title: String,
        detail: String? = null,
    ): Int? {
        // withTimeoutOrNull gives null on timeout, so the prompt's own null (confirmed) is wrapped to tell them apart.
        val answer = withTimeoutOrNull(PROMPT_TIMEOUT_MS) { Answer(prompt(activity, title, detail)) }
        return if (answer == null) TIMEOUT else answer.code
    }

    private class Answer(val code: Int?)

    private suspend fun prompt(
        activity: ComponentActivity,
        title: String,
        detail: String?,
    ): Int? =
        suspendCancellableCoroutine { continuation ->
            val executor = ContextCompat.getMainExecutor(activity)
            val cancellation = AtomicReference<CancellationSignal?>(null)
            val callback =
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onAuthenticationError(
                        errorCode: Int,
                        errString: CharSequence?,
                    ) {
                        if (continuation.isActive) continuation.resume(errorCode)
                    }
                }
            continuation.invokeOnCancellation { cancellation.get()?.cancel() }
            val signal = CancellationSignal()
            cancellation.set(signal)
            val prompt =
                runCatching {
                    if (Build.VERSION.SDK_INT >= 36) {
                        val builder = BiometricPrompt.Builder(activity).setTitle(title)
                        detail?.let { builder.setDescription(it) }
                        configureAuthenticators(
                            set = builder::setAllowedAuthenticators,
                            setDeviceCredential = builder::setDeviceCredentialAllowed,
                        )
                        builder.build()
                    } else {
                        buildWithReflection(activity, title, detail)
                    }
                }.getOrNull()
            if (prompt == null || runCatching { prompt.authenticate(signal, executor, callback) }.isFailure) {
                if (continuation.isActive) continuation.resume(PROMPT_FAILED)
            }
        }

    suspend fun tap(
        activity: ComponentActivity,
        proposalId: String,
        summary: String,
        actionKey: String,
    ): ConfirmedTap? =
        if (confirm(activity, activity.getString(R.string.futures_confirm_title), summary)) {
            ConfirmedTap.fromBiometric(proposalId, at = System.currentTimeMillis(), actionKey = actionKey)
        } else {
            null
        }

    private fun configureAuthenticators(
        set: (Int) -> Any,
        setDeviceCredential: (Boolean) -> Any,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            set(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            setDeviceCredential(true)
        }
    }

    /** API 29–35 expose Builder at runtime but not in the compileSdk 36 stubs. */
    private fun buildWithReflection(
        context: Context,
        title: String,
        detail: String?,
    ): BiometricPrompt {
        val builderClass = Class.forName("android.hardware.biometrics.BiometricPrompt\$Builder")
        val builder = builderClass.getConstructor(Context::class.java).newInstance(context)
        builderClass.getMethod("setTitle", CharSequence::class.java).invoke(builder, title)
        detail?.let { builderClass.getMethod("setDescription", CharSequence::class.java).invoke(builder, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builderClass.getMethod("setAllowedAuthenticators", Int::class.javaPrimitiveType).invoke(
                builder,
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            builderClass.getMethod("setDeviceCredentialAllowed", Boolean::class.javaPrimitiveType).invoke(builder, true)
        }
        return builderClass.getMethod("build").invoke(builder) as BiometricPrompt
    }
}
