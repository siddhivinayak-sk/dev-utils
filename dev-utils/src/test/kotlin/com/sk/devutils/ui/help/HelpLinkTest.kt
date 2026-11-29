package com.sk.devutils.ui.help

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

class HelpLinkTest {

    @Test
    fun devUtilsLinksParseIntoTheirKinds() {
        assertEquals(HelpLink.Example(null, "encode-text"), HelpLink.parse("devutils:example/encode-text"))
        assertEquals(HelpLink.Example("base64", "encode-text"), HelpLink.parse("devutils:example/base64/encode-text"))
        assertEquals(HelpLink.Open("crypto.symmetric"), HelpLink.parse("devutils:open/crypto.symmetric"))
        assertEquals(HelpLink.Option(null, "mode"), HelpLink.parse("devutils:option/mode"))
        assertEquals(HelpLink.Option("base64", "mode"), HelpLink.parse("devutils:option/base64/mode"))
        assertEquals(HelpLink.Blocked, HelpLink.parse("devutils:unknown/x"))
        assertEquals(HelpLink.Blocked, HelpLink.parse("devutils:open"))
    }

    @Test
    fun pageAndAnchorLinksStayInsideHelp() {
        assertEquals(HelpLink.Page("base64", null), HelpLink.parse("utility:base64"))
        assertEquals(HelpLink.Page("base64", "mode"), HelpLink.parse("utility:base64#mode"))
        assertEquals(HelpLink.Page("url", "inputs"), HelpLink.parse("../utilities/url.md#inputs"))
        assertEquals(HelpLink.Page("getting-started", null), HelpLink.parse("getting-started.md"))
        assertEquals(HelpLink.Anchor("options"), HelpLink.parse("#options"))
    }

    @Test
    fun onlyHttpLinksLeaveHelpAndEverythingElseIsBlocked() {
        assertEquals(HelpLink.External(URI("https://example.com/a?b=c")), HelpLink.parse("https://example.com/a?b=c"))
        assertEquals(HelpLink.Blocked, HelpLink.parse("file:///etc/passwd"))
        assertEquals(HelpLink.Blocked, HelpLink.parse("javascript:alert(1)"))
        assertEquals(HelpLink.Blocked, HelpLink.parse("http://"))
        assertEquals(HelpLink.Blocked, HelpLink.parse(""))
        assertEquals(HelpLink.Blocked, HelpLink.parse("page.html"))
    }
}
