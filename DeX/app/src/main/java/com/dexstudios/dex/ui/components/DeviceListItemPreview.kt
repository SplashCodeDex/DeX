package com.dexstudios.dex.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.dexstudios.dex.core.designsystem.theme.DeXTheme
import com.dexstudios.dex.network.DiscoveredDevice
import com.dexstudios.dex.network.RegisterDto

@Preview(showBackground = true)
@Composable
fun DeviceListItemUntrustedPreview() {
    DeXTheme {
        val device = DiscoveredDevice(
            ip = "192.168.1.100",
            info = RegisterDto(
                alias = "Gaming PC",
                version = "1.0",
                deviceModel = "Windows Desktop",
                deviceType = "PC",
                fingerprint = "fake_fingerprint",
                port = 8080,
                protocol = "http",
                download = true,
                battery = 85,
                isCharging = false,
                wifiBand = "5GHz",
            ),
        )
        DeviceListItem(
            device = device,
            onClick = {},
            isTrusted = false,
        )
    }
}

@Preview(showBackground = true)
@Composable
fun DeviceListItemTrustedPreview() {
    DeXTheme {
        val device = DiscoveredDevice(
            ip = "192.168.1.101",
            info = RegisterDto(
                alias = "Work Laptop with a Very Long Name",
                version = "1.0",
                deviceModel = "MacBook Pro",
                deviceType = "Laptop",
                fingerprint = "fake_fingerprint_2",
                port = 8080,
                protocol = "http",
                download = true,
                battery = 42,
                isCharging = true,
                wifiBand = "5GHz",
            ),
        )
        DeviceListItem(
            device = device,
            onClick = {},
            isTrusted = true,
        )
    }
}
