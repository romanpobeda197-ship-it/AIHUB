package me.rerere.rikkahub.ui.activity

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.kaithub.KAIT_HUB_TELEGRAM_RETURN_URI

/** Returns to the active chat task when the browser uses the regular Custom Tab. */
class KaitHubTelegramReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == Intent.ACTION_VIEW && intent.dataString == KAIT_HUB_TELEGRAM_RETURN_URI) {
            startActivity(Intent(this, RouteActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            })
        }
        finish()
    }
}
