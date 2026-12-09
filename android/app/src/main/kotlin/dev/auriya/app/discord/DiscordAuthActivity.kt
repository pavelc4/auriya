package dev.auriya.app.discord

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.auriya.app.MainActivity

/**
 * Receives Discord's OAuth2 PKCE browser callback and resumes MainActivity cleanly.
 */
class DiscordAuthActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleCallback(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCallback(intent)
    }

    private fun handleCallback(intent: Intent?) {
        intent?.data?.let { uri ->
            DiscordAuthManager.getInstance(this).handleRedirect(uri)
        }
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        finish()
    }
}
