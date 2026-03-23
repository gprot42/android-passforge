package com.passforge.service

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.autofill.AutofillId
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Method

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AutofillServiceParseTest {

    private lateinit var service: PassForgeAutofillService

    @Before
    fun setup() {
        service = PassForgeAutofillService()
    }

    @Test
    fun `parseNode extracts username from autofill hints`() {
        val node = mockViewNode(
            autofillId = mock(),
            autofillHints = arrayOf("username"),
            inputType = 0
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.any { it.second.any { h -> h.contains("username", ignoreCase = true) } })
    }

    @Test
    fun `parseNode extracts password from inputType`() {
        val autofillId: AutofillId = mock()
        val node = mockViewNode(
            autofillId = autofillId,
            autofillHints = null,
            hint = null,
            idEntry = null,
            text = null,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.any { it.second.any { h -> h.contains("password", ignoreCase = true) } })
    }

    @Test
    fun `parseNode extracts email from hint text`() {
        val node = mockViewNode(
            autofillId = mock(),
            autofillHints = null,
            hint = "Email address",
            inputType = 0
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.any { it.second.any { h -> h.contains("email", ignoreCase = true) } })
    }

    @Test
    fun `parseNode skips nodes with no autofillId`() {
        val node = mockViewNode(
            autofillId = null,
            autofillHints = arrayOf("username"),
            inputType = 0
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.isEmpty())
    }

    @Test
    fun `parseNode recurses into children`() {
        val childId: AutofillId = mock()
        val child = mockViewNode(
            autofillId = childId,
            autofillHints = arrayOf("password"),
            inputType = 0
        )

        val parent = mockViewNode(
            autofillId = null,
            autofillHints = null,
            inputType = 0,
            children = listOf(child)
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(parent) { id, hints -> fields.add(id to hints) }

        assertEquals(1, fields.size)
        assertTrue(fields[0].second.contains("password"))
    }

    @Test
    fun `parseNode detects web password inputType`() {
        val autofillId: AutofillId = mock()
        val node = mockViewNode(
            autofillId = autofillId,
            autofillHints = null,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.any { it.second.contains("password") })
    }

    @Test
    fun `parseNode detects email inputType`() {
        val autofillId: AutofillId = mock()
        val node = mockViewNode(
            autofillId = autofillId,
            autofillHints = null,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )

        val fields = mutableListOf<Pair<AutofillId, List<String>>>()
        invokeParseNode(node) { id, hints -> fields.add(id to hints) }

        assertTrue(fields.any { it.second.contains("email") })
    }

    private fun mockViewNode(
        autofillId: AutofillId? = null,
        autofillHints: Array<String>? = null,
        hint: String? = null,
        idEntry: String? = null,
        text: CharSequence? = null,
        inputType: Int = 0,
        children: List<AssistStructure.ViewNode> = emptyList()
    ): AssistStructure.ViewNode {
        return mock {
            on { this.autofillId } doReturn autofillId
            on { this.autofillHints } doReturn autofillHints
            on { this.hint } doReturn hint
            on { this.idEntry } doReturn idEntry
            on { this.text } doReturn text
            on { this.inputType } doReturn inputType
            on { this.childCount } doReturn children.size
            on { getChildAt(any()) } doAnswer { invocation ->
                children[invocation.getArgument(0)]
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun invokeParseNode(
        node: AssistStructure.ViewNode,
        onField: (AutofillId, List<String>) -> Unit
    ) {
        val method = PassForgeAutofillService::class.java.getDeclaredMethod(
            "parseNode",
            AssistStructure.ViewNode::class.java,
            Function2::class.java
        )
        method.isAccessible = true
        method.invoke(service, node, onField)
    }
}
