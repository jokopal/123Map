package app.map123

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import app.map123.core.designsystem.MapTheme
import app.map123.gnss.ntrip.NtripConfig
import app.map123.gnss.ntrip.NtripVersion
import app.map123.gnss.ntrip.SourcetableEntry
import app.map123.gnss.transport.PairedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GnssDialogsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun configValidation() {
        assertEquals(
            NtripConfig("caster.example", 2101, "CBDG", "u", "p", NtripVersion.V1),
            ntripConfigOrNull(" caster.example ", "2101", " CBDG ", " u ", "p", NtripVersion.V1),
        )
        assertNull(ntripConfigOrNull("", "2101", "M", "", "", NtripVersion.V2))
        assertNull(ntripConfigOrNull("h", "0", "M", "", "", NtripVersion.V2))
        assertNull(ntripConfigOrNull("h", "70000", "M", "", "", NtripVersion.V2))
        assertNull(ntripConfigOrNull("h", "2101", " ", "", "", NtripVersion.V2))
    }

    @Test fun ntripDialogBuildsConfigAndListsMountpoints() {
        var connected: NtripConfig? = null
        val table = listOf(SourcetableEntry("CBDG", "Bandung", "RTCM 3.2", "", "GPS", "InaCORS", "IDN", null, null, false))
        rule.setContent {
            MapTheme { NtripDialog(null, false, { connected = it }, {}, {}, fetchMountpoints = { table }) }
        }
        rule.onNodeWithText("Connect").assertIsNotEnabled()
        rule.onNodeWithTag("ntrip_host").performTextInput("caster.example")
        rule.onNodeWithText("Load mountpoint list").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("CBDG  ·  Bandung  ·  RTCM 3.2").performClick()
        rule.onNodeWithTag("ntrip_user").performScrollTo().performTextInput("surveyor")
        rule.onNodeWithTag("ntrip_pass").performScrollTo().performTextInput("secret")
        rule.onNodeWithTag("ntrip_port").performScrollTo().performTextReplacement("2102")
        rule.onNodeWithText("NTRIP 1.0").performScrollTo().performClick()
        rule.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals(NtripConfig("caster.example", 2102, "CBDG", "surveyor", "secret", NtripVersion.V1), connected)
    }

    @Test fun ntripDialogShowsListError() {
        rule.setContent {
            MapTheme { NtripDialog(null, false, {}, {}, {}, fetchMountpoints = { error("offline") }) }
        }
        rule.onNodeWithTag("ntrip_host").performTextInput("caster.example")
        rule.onNodeWithText("Load mountpoint list").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Could not load the mountpoint list. Check the address and internet.").performScrollTo().assertIsDisplayed()
    }

    @Test fun disconnectShownOnlyWhenConnected() {
        var disconnected = false
        rule.setContent {
            MapTheme { NtripDialog(NtripConfig("h", 2101, "M"), true, {}, { disconnected = true }, {}, fetchMountpoints = { emptyList() }) }
        }
        rule.onNodeWithText("Disconnect").performScrollTo().performClick()
        assertEquals(true, disconnected)
    }

    @Test fun bluetoothPickerPicksAndExplainsEmptyList() {
        var picked: PairedDevice? = null
        val devices = listOf(PairedDevice("RTK Rover", "00:11:22:33:44:55"))
        rule.setContent { MapTheme { BluetoothPickerDialog(devices, null, { picked = it }, {}, {}) } }
        rule.onNodeWithText("RTK Rover").performClick()
        assertEquals(devices[0], picked)
    }

    @Test fun bluetoothPickerEmpty() {
        rule.setContent { MapTheme { BluetoothPickerDialog(emptyList(), null, {}, {}, {}) } }
        rule.onNodeWithText("No paired devices. Pair your receiver in the phone's Bluetooth settings first.").assertIsDisplayed()
    }

    @Test fun tcpDialogValidatesAddress() {
        var picked: String? = null
        rule.setContent { MapTheme { TcpReceiverDialog(null, { picked = it }, {}) } }
        rule.onNodeWithTag("tcp_host_port").performTextReplacement("192.168.4.1")
        rule.onNodeWithText("Connect").assertIsNotEnabled()
        rule.onNodeWithTag("tcp_host_port").performTextReplacement(" rover.local:2000 ")
        rule.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals("rover.local:2000", picked)
    }

    @Test fun usbDialogPicksReceiverAndBaud() {
        var picked: Pair<app.map123.gnss.transport.UsbReceiver, Int>? = null
        val r = app.map123.gnss.transport.UsbReceiver("u-blox GNSS", 0x1546, 0x01A9)
        rule.setContent { MapTheme { UsbReceiverDialog(listOf(r), null, 115200, { a, b -> picked = a to b }, {}) } }
        rule.onNodeWithText("Baud rate: 115200").performClick()
        rule.onNodeWithText("38400").performClick()
        rule.onNodeWithText("Connect").assertIsEnabled().performClick()
        assertEquals(r to 38400, picked)
    }

    @Test fun usbDialogEmpty() {
        rule.setContent { MapTheme { UsbReceiverDialog(emptyList(), null, 115200, { _, _ -> }, {}) } }
        rule.onNodeWithText("No USB receiver found. Plug it in with an OTG cable and open this again.").assertIsDisplayed()
        rule.onNodeWithText("Connect").assertIsNotEnabled()
    }
}
