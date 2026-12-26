package de.silvertax.merks

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder

/**
 * The phone's side of the "Merks" account. The account is there only so the phone keeps a calendar of
 * Merks's own that other apps can read (see [MerksCalendar]): no password, nothing to sign in to. When
 * Merks is uninstalled, the account goes, and the phone removes the calendar with it.
 */
class MerksAccountService : Service() {
    private val authenticator by lazy { Authenticator(this) }

    override fun onBind(intent: Intent?): IBinder? = authenticator.iBinder

    private class Authenticator(private val ctx: Context) : AbstractAccountAuthenticator(ctx) {
        /** "Add account" in the phone's settings leads to the page of Merks's settings where the calendar is switched on. */
        override fun addAccount(
            response: AccountAuthenticatorResponse?, accountType: String?, authTokenType: String?,
            requiredFeatures: Array<out String>?, options: Bundle?,
        ): Bundle = Bundle().apply { putParcelable(AccountManager.KEY_INTENT, SettingsActivity.intent(ctx, SettingsActivity.Page.CALENDAR)) }

        override fun editProperties(response: AccountAuthenticatorResponse?, accountType: String?): Bundle? = null

        override fun confirmCredentials(response: AccountAuthenticatorResponse?, account: Account?, options: Bundle?): Bundle? = null

        override fun getAuthToken(
            response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?,
        ): Bundle? = null

        override fun getAuthTokenLabel(authTokenType: String?): String? = null

        override fun updateCredentials(
            response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?,
        ): Bundle? = null

        override fun hasFeatures(response: AccountAuthenticatorResponse?, account: Account?, features: Array<out String>?): Bundle =
            Bundle().apply { putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false) }
    }
}
