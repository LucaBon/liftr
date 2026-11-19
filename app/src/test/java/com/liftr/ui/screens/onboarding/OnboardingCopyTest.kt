package com.liftr.ui.screens.onboarding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

/** The shipped app does not mention the live rep counter, which is a development tool. */
class OnboardingCopyTest {

    @Test
    fun `first set onboarding text does not mention a rep count`() {
        val xml = File("src/main/res/values/strings_onboarding.xml").readText()
        val body = Regex("""<string name="onboarding_first_set_body_v2">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1)
        assertNotNull("string present", body)
        assertFalse(body!!.contains("rep count", ignoreCase = true))
    }
}
