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

    fun initialize(onReady: (String) -> Unit) {
        PublicClientApplication.createSingleAccountPublicClientApplication(
            appContext,
            R.raw.auth_config,
            object : IPublicClientApplication.ISingleAccountApplicationCreatedListener {
                override fun onCreated(app: ISingleAccountPublicClientApplication) {
                    application = app
                    onReady("Sẵn sàng đăng nhập OneDrive.")
                }

                override fun onError(exception: MsalException) {
                    initializationError = exception.localizedMessage ?: "Không khởi tạo được MSAL."
                    onReady(initializationError!!)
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
        // In SINGLE-account mode, first-time authentication must use signIn().
        // acquireToken() is for reauthorizing an account that is already signed in.
        client.signIn(parameters)
    }

    fun acquireTokenSilently(onResult: (Result<String>) -> Unit) {
        val client = application
        if (client == null) {
            onResult(Result.failure(IllegalStateException("MSAL chưa sẵn sàng.")))
            return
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
