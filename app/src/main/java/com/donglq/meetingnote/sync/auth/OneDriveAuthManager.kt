package com.donglq.meetingnote.sync.auth

import android.app.Activity
import android.content.Context
import com.donglq.meetingnote.R
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.IPublicClientApplication
import com.microsoft.identity.client.ISingleAccountPublicClientApplication
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.SignInParameters
import com.microsoft.identity.client.exception.MsalException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Microsoft Entra sign-in only. This class never reads meeting files or Vault keys.
 * Access tokens are kept inside MSAL; callers receive only a user-facing status.
 */
class OneDriveAuthManager(context: Context) {
    companion object {
        private val GRAPH_SCOPES = arrayOf("Files.ReadWrite")
        private const val AUTHORITY = "https://login.microsoftonline.com/f9747091-70b3-46fb-a756-82f8fac4e17d"
    }

    private val appContext = context.applicationContext
    @Volatile private var application: ISingleAccountPublicClientApplication? = null
    @Volatile private var initializationError: String? = null
    private val initializationLock = Any()
    private var initializationStarted = false
    private val pendingTokenCallbacks = mutableListOf<(Result<String>) -> Unit>()

    fun initialize(onReady: (String) -> Unit) {
        synchronized(initializationLock) {
            if (application != null) {
                onReady("Sẵn sàng đăng nhập OneDrive.")
                return
            }
            if (initializationError != null) {
                onReady(initializationError!!)
                return
            }
            if (initializationStarted) return
            initializationStarted = true
        }
        PublicClientApplication.createSingleAccountPublicClientApplication(
            appContext,
            R.raw.auth_config,
            object : IPublicClientApplication.ISingleAccountApplicationCreatedListener {
                override fun onCreated(app: ISingleAccountPublicClientApplication) {
                    val waiting = synchronized(initializationLock) {
                        application = app
                        pendingTokenCallbacks.toList().also { pendingTokenCallbacks.clear() }
                    }
                    onReady("Sẵn sàng đăng nhập OneDrive.")
                    // Resume requests queued while MSAL was starting.
                    waiting.forEach { callback -> acquireTokenSilently(callback) }
                }

                override fun onError(exception: MsalException) {
                    val message = exception.localizedMessage ?: "Không khởi tạo được MSAL."
                    val waiting = synchronized(initializationLock) {
                        initializationError = message
                        pendingTokenCallbacks.toList().also { pendingTokenCallbacks.clear() }
                    }
                    onReady(message)
                    waiting.forEach { callback ->
                        callback(Result.failure(IllegalStateException(message, exception)))
                    }
                }
            }
        )
    }

    fun signIn(activity: Activity, onResult: (String) -> Unit) {
        val client = application
        if (client == null) {
            onResult(initializationError ?: "MSAL đang khởi tạo. Bạn thử lại sau ít giây nhé.")
            return
        }

        // The app uses MSAL SINGLE-account mode. Never call signIn() when an
        // account is already cached; MSAL rejects that request. Reuse the
        // current account and let the caller acquire its token silently.
        client.getCurrentAccountAsync(object : ISingleAccountPublicClientApplication.CurrentAccountCallback {
            override fun onAccountLoaded(activeAccount: com.microsoft.identity.client.IAccount?) {
                if (activeAccount != null) {
                    onResult("Đã có tài khoản Microsoft đăng nhập. Đang dùng tài khoản hiện có để kết nối OneDrive.")
                } else {
                    startInteractiveSignIn(client, activity, onResult)
                }
            }

            override fun onAccountChanged(
                priorAccount: com.microsoft.identity.client.IAccount?,
                currentAccount: com.microsoft.identity.client.IAccount?
            ) {
                // Account state is handled by onAccountLoaded for this request.
            }

            override fun onError(exception: MsalException) {
                onResult("Không kiểm tra được tài khoản Microsoft hiện có: ${exception.localizedMessage ?: "Lỗi MSAL."}")
            }
        })
    }

    private fun startInteractiveSignIn(
        client: ISingleAccountPublicClientApplication,
        activity: Activity,
        onResult: (String) -> Unit
    ) {
        val parameters = SignInParameters.builder()
            .withActivity(activity)
            .withScopes(GRAPH_SCOPES.toList())
            .withCallback(object : AuthenticationCallback {
                override fun onSuccess(authenticationResult: IAuthenticationResult) {
                    // Never log or persist the access token. MSAL owns token caching.
                    onResult("Đã đăng nhập Microsoft thành công. OneDrive sẵn sàng cho bước kiểm tra kết nối.")
                }

                override fun onError(exception: MsalException) {
                    onResult("Đăng nhập chưa thành công: ${exception.localizedMessage ?: "Lỗi xác thực Microsoft."}")
                }

                override fun onCancel() {
                    onResult("Bạn đã hủy đăng nhập Microsoft.")
                }
            })
            .build()
        client.signIn(parameters)
    }

    /** Obtain a current token from MSAL's cache; MSAL refreshes it when needed. */
    suspend fun acquireTokenSilently(): String = suspendCancellableCoroutine { continuation ->
        acquireTokenSilently { result ->
            if (continuation.isActive) continuation.resumeWith(result)
        }
    }

    fun acquireTokenSilently(onResult: (Result<String>) -> Unit) {
        val client = synchronized(initializationLock) {
            application ?: run {
                val error = initializationError
                if (error != null) {
                    onResult(Result.failure(IllegalStateException(error)))
                } else {
                    // AutoSync may start before MSAL's asynchronous factory callback.
                    pendingTokenCallbacks += onResult
                }
                return
            }
        }
        client.acquireTokenSilentAsync(
            GRAPH_SCOPES,
            AUTHORITY,
            object : AuthenticationCallback {
                override fun onSuccess(authenticationResult: IAuthenticationResult) {
                    onResult(Result.success(authenticationResult.accessToken))
                }

                override fun onError(exception: MsalException) {
                    onResult(Result.failure(exception))
                }

                override fun onCancel() {
                    onResult(Result.failure(IllegalStateException("Yêu cầu token đã bị hủy.")))
                }
            }
        )
    }
}
