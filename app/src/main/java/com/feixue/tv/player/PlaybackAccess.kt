package com.feixue.tv.player

import android.app.Activity
import android.content.Intent
import com.feixue.tv.UserCenterActivity

internal object PlaybackAccess {
    val isAuthorized: Boolean
        get() = SourceAccount.profile != null

    fun requireAuthorization(activity: Activity): Boolean {
        if (isAuthorized) return true
        activity.startActivity(UserCenterActivity.signInIntent(activity))
        return false
    }
}
