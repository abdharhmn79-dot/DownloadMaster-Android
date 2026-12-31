package com.downloadmaster.feature.cloud

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.downloadmaster.core.cloud.CloudException
import com.downloadmaster.core.cloud.DropboxSession
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

const val DROPBOX_REDIRECT = "downloadmaster://oauth/dropbox"

/** Finishes the Dropbox sign-in. Any app can send this intent, so the state is verified. */
@AndroidEntryPoint
class OAuthRedirectActivity : ComponentActivity() {
    @Inject
    lateinit var dropbox: DropboxSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent.data
        lifecycleScope.launch {
            val message = try {
                dropbox.complete(data?.getQueryParameter("code"), data?.getQueryParameter("state"), DROPBOX_REDIRECT)
                R.string.cloud_dropbox_connected
            } catch (_: CloudException) {
                R.string.cloud_sign_in_failed
            }
            Toast.makeText(this@OAuthRedirectActivity, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
