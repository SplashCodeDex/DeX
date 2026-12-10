package com.dexstudios.dex.core.domain.handoff

import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HandoffOpenPayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HandoffParserTest {

    @Test
    fun `rejects unsafe schemes local paths and control characters`() {
        val unsafeInputs = listOf(
            "file:///etc/passwd",
            "FILE:///C:/Windows/System32/cmd.exe",
            "javascript:alert(1)",
            "JAVASCRIPT:void(0)",
            "cmd:/c calc.exe",
            "vbscript:msgbox(1)",
            "data:text/html,<script>alert(1)</script>",
            "smb://192.168.1.5/share",
            "intent://scan/#Intent;end",
            "C:\\Windows\\notepad.exe",
            "\\\\fileserver\\share\\doc.pdf",
            "/etc/hosts",
        )

        for (bad in unsafeInputs) {
            val result = assertIs<HandoffParseResult.Rejected>(HandoffParser.parse(bad), "Must reject: $bad")
            assertEquals(HandoffRejectReason.UNSAFE_SCHEME, result.reason, "Wrong reject reason for $bad")
        }

        val controlResult = assertIs<HandoffParseResult.Rejected>(HandoffParser.parse("https://example.com\r\nEvil"))
        assertEquals(HandoffRejectReason.CONTROL_CHARACTERS, controlResult.reason)

        // Inbound payload validation must also reject unsafe schemes.
        val badInbound = HandoffParser.validateInbound(
            HandoffOpenPayload(url = "file:///tmp/evil.sh", kind = FieldNames.KIND_WEB),
        )
        assertIs<HandoffParseResult.Rejected>(badInbound)
    }

    @Test
    fun `extracts and injects timestamps for youtube vimeo and twitch`() {
        val ytWatch = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=1m35s"),
        ).handoff
        assertEquals(HandoffKind.VIDEO, ytWatch.kind)
        assertEquals(VideoProvider.YOUTUBE, ytWatch.videoProvider)
        assertEquals(95L, ytWatch.timestampSec)

        val ytInjected = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://youtu.be/dQw4w9WgXcQ?t=10", overrideTimestampSec = 240L),
        ).handoff
        assertEquals(240L, ytInjected.timestampSec)
        assertEquals("https://youtu.be/dQw4w9WgXcQ?t=240", ytInjected.url)

        val vimeo = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://vimeo.com/76979871#t=2m05s"),
        ).handoff
        assertEquals(VideoProvider.VIMEO, vimeo.videoProvider)
        assertEquals(125L, vimeo.timestampSec)

        val vimeoInjected = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://vimeo.com/76979871", overrideTimestampSec = 75L),
        ).handoff
        assertEquals("https://vimeo.com/76979871#t=75s", vimeoInjected.url)

        val twitch = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://www.twitch.tv/videos/123456789?t=1h2m3s"),
        ).handoff
        assertEquals(VideoProvider.TWITCH, twitch.videoProvider)
        assertEquals(3723L, twitch.timestampSec)

        val twitchInjected = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://www.twitch.tv/videos/123456789", overrideTimestampSec = 135L),
        ).handoff
        assertEquals("https://www.twitch.tv/videos/123456789?t=0h2m15s", twitchInjected.url)
    }

    @Test
    fun `detects map urls geo uris coordinates and street addresses`() {
        val gmaps = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://maps.google.com/?q=Golden+Gate+Bridge"),
        ).handoff
        assertEquals(HandoffKind.MAP, gmaps.kind)

        val geo = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("geo:37.7749,-122.4194?q=San+Francisco"),
        ).handoff
        assertEquals(HandoffKind.MAP, geo.kind)

        val coords = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("48.8566, 2.3522"),
        ).handoff
        assertEquals(HandoffKind.MAP, coords.kind)
        assertEquals("geo:48.8566,2.3522?q=48.8566,2.3522", coords.url)

        val addr = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("221B Baker Street, London"),
        ).handoff
        assertEquals(HandoffKind.MAP, addr.kind)
        assertTrue(addr.url.startsWith("geo:0,0?q=221B%20Baker%20Street"))

        val www = assertIs<HandoffParseResult.Valid>(HandoffParser.parse("www.kotlinlang.org")).handoff
        assertEquals(HandoffKind.WEB, www.kind)
        assertEquals("https://www.kotlinlang.org", www.url)
    }

    @Test
    fun `handles uppercase fragment timestamp and rejects spoofed google map hosts`() {
        val ytUpperFrag = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ#T=90s"),
        ).handoff
        assertEquals(90L, ytUpperFrag.timestampSec)

        val vimeoUpperFrag = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://vimeo.com/76979871#T=1m15s"),
        ).handoff
        assertEquals(75L, vimeoUpperFrag.timestampSec)

        // Genuine regional Google Maps URLs still classify as MAP.
        val ukMaps = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://maps.google.co.uk/?q=London"),
        ).handoff
        assertEquals(HandoffKind.MAP, ukMaps.kind)

        // Spoofed domains must NEVER classify as MAP.
        val spoofedSubdomain = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://maps.google.evil.com/?q=phish"),
        ).handoff
        assertEquals(HandoffKind.WEB, spoofedSubdomain.kind)

        val spoofedPath = assertIs<HandoffParseResult.Valid>(
            HandoffParser.parse("https://www.google.evil.com/maps/place/test"),
        ).handoff
        assertEquals(HandoffKind.WEB, spoofedPath.kind)
    }
}
