/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YoutubeiIframeApiParserTest {
    @Test
    fun extractsPlayerIdFromRealEscapedIframeApiSnippet() {
        val realIframeApiSnippet =
            """
            var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/9f4cc5e4\/www-widgetapi.vflset\/www-widgetapi.js';
            try{var ttPolicy=window.trustedTypes.createPolicy("youtube-widget-api",{createScriptURL:function(x){return x}});scriptUrl=ttPolicy.createScriptURL(scriptUrl)}catch(e){}
            var YT;if(!window["YT"])YT={loading:0,loaded:0};
            """.trimIndent()

        assertEquals("9f4cc5e4", YoutubeiHttpClient.extractPlayerIdFromIframeApi(realIframeApiSnippet))
    }

    @Test
    fun extractsPlayerIdWithDotsHyphensAndUnescapedFallback() {
        val escapedWithSymbols =
            """var scriptUrl = 'https:\/\/www.youtube.com\/s\/player\/ab_12-34.56\/www-widgetapi.vflset\/www-widgetapi.js';"""
        assertEquals("ab_12-34.56", YoutubeiHttpClient.extractPlayerIdFromIframeApi(escapedWithSymbols))

        val unescapedUrl =
            """var scriptUrl = 'https://www.youtube.com/s/player/deadbeef/www-widgetapi.vflset/www-widgetapi.js';"""
        assertEquals("deadbeef", YoutubeiHttpClient.extractPlayerIdFromIframeApi(unescapedUrl))
    }

    @Test
    fun returnsNullWhenPlayerIdMissing() {
        assertNull(YoutubeiHttpClient.extractPlayerIdFromIframeApi(""))
        assertNull(YoutubeiHttpClient.extractPlayerIdFromIframeApi("var YT = { loading: 0 };"))
    }
}
