package com.aiceviri.app

import android.Manifest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uygulama emülatörde açılıyor ve birkaç saniye çökmeden ayakta kalıyor mu. */
@RunWith(AndroidJUnit4::class)
class AppLaunchTest {
    @get:Rule
    val mic: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.BLUETOOTH_CONNECT,
    )

    @Test
    fun appStartsAndStaysUp() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            Thread.sleep(4_000)
            // Çökmedi ve ekranda (bir sistem penceresi önüne geçse bile STARTED kalır)
            assertTrue("Uygulama kapandı: ${scenario.state}", scenario.state.isAtLeast(Lifecycle.State.STARTED))
        }
    }
}
