package com.passforge.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.passforge.util.Debug

class AutofillAuthActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val username = intent.getStringExtra(EXTRA_USERNAME) ?: ""
        val password = intent.getStringExtra(EXTRA_PASSWORD) ?: ""
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        val usernameIds = intent.getParcelableArrayExtra(EXTRA_USERNAME_IDS)
            ?.filterIsInstance<AutofillId>() ?: emptyList()
        val passwordIds = intent.getParcelableArrayExtra(EXTRA_PASSWORD_IDS)
            ?.filterIsInstance<AutofillId>() ?: emptyList()

        Debug.log("AutofillAuthActivity: title=$title, usernameIds=${usernameIds.size}, passwordIds=${passwordIds.size}")

        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_2).apply {
            setTextViewText(android.R.id.text1, title)
            setTextViewText(android.R.id.text2, username)
        }

        val builder = Dataset.Builder(presentation)
        var hasValue = false

        for (id in usernameIds) {
            builder.setValue(id, AutofillValue.forText(username))
            hasValue = true
            Debug.log("AutofillAuthActivity: setting username on id=$id")
        }
        for (id in passwordIds) {
            builder.setValue(id, AutofillValue.forText(password))
            hasValue = true
            Debug.log("AutofillAuthActivity: setting password on id=$id")
        }

        if (hasValue) {
            val resultIntent = Intent().apply {
                putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
            }
            setResult(RESULT_OK, resultIntent)
            Debug.log("AutofillAuthActivity: returning dataset via RESULT_OK")
        } else {
            setResult(RESULT_CANCELED)
            Debug.log("AutofillAuthActivity: no fields, canceling")
        }

        finish()
    }

    companion object {
        const val EXTRA_USERNAME = "extra_username"
        const val EXTRA_PASSWORD = "extra_password"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_USERNAME_IDS = "extra_username_ids"
        const val EXTRA_PASSWORD_IDS = "extra_password_ids"

        fun createIntent(
            context: Context,
            entry: com.passforge.data.KeeEntry,
            usernameIds: List<AutofillId>,
            passwordIds: List<AutofillId>
        ): Intent {
            return Intent(context, AutofillAuthActivity::class.java).apply {
                putExtra(EXTRA_USERNAME, entry.username)
                putExtra(EXTRA_PASSWORD, entry.password)
                putExtra(EXTRA_TITLE, entry.title)
                putExtra(EXTRA_USERNAME_IDS, usernameIds.toTypedArray())
                putExtra(EXTRA_PASSWORD_IDS, passwordIds.toTypedArray())
            }
        }
    }
}
