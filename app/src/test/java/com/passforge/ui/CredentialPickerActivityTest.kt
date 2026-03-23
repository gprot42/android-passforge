package com.passforge.ui

import android.app.Activity
import android.content.Intent
import androidx.credentials.provider.PendingIntentHandler
import com.passforge.data.KeeEntry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = com.passforge.PassForgeApplication::class)
class CredentialPickerActivityTest {

    @Test
    fun `returnCredential sets RESULT_OK and finishes`() {
        val activity = buildActivity()
        val method = getReturnCredentialMethod()

        val entry = KeeEntry("test-uuid", "Test Site", "testuser", "testpass", "https://test.com", "", "")
        method.invoke(activity, entry)

        val shadow = shadowOf(activity)
        assertEquals(Activity.RESULT_OK, shadow.resultCode)
        assertTrue(activity.isFinishing)
        assertNotNull(shadow.resultIntent)
    }

    @Test
    fun `returnCredential puts credential data in intent via PendingIntentHandler`() {
        val activity = buildActivity()
        val method = getReturnCredentialMethod()

        val entry = KeeEntry("uuid", "Title", "myuser", "mypass", "", "", "")
        method.invoke(activity, entry)

        val shadow = shadowOf(activity)
        val resultIntent = shadow.resultIntent
        assertNotNull(resultIntent)
        assertTrue(
            resultIntent.extras?.keySet()?.any {
                it.contains("credential", ignoreCase = true)
            } == true
        )
    }

    private fun buildActivity(): CredentialPickerActivity {
        val controller: ActivityController<CredentialPickerActivity> =
            Robolectric.buildActivity(CredentialPickerActivity::class.java)
        val activity = controller.get()
        val repoField = CredentialPickerActivity::class.java.getDeclaredField("repository")
        repoField.isAccessible = true
        repoField.set(activity, (activity.application as com.passforge.PassForgeApplication).repository)
        return activity
    }

    private fun getReturnCredentialMethod() =
        CredentialPickerActivity::class.java.getDeclaredMethod(
            "returnCredential",
            KeeEntry::class.java
        ).also { it.isAccessible = true }
}
