package com.downloadmaster.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLogicTest {
    @Test fun tabsOpenSelectAndClose() {
        var tabs = Tabs.initial.open("https://a.example")
        assertEquals(2, tabs.items.size)
        assertEquals("https://a.example", tabs.active.url)
        tabs = tabs.select(1).open("https://b.example", select = false)
        assertEquals(listOf("", "https://b.example", "https://a.example"), tabs.items.map { it.url })
        assertEquals(1L, tabs.activeId)
        tabs = tabs.close(1)
        assertEquals("https://b.example", tabs.active.url)
        tabs = tabs.close(tabs.activeId).close(2)
        assertEquals(1, tabs.items.size)
        assertEquals("", tabs.active.url)
    }

    @Test fun privateTabsCloseTogether() {
        val tabs = Tabs.initial.open("https://p.example", private = true).open("https://q.example", private = true)
        assertTrue(tabs.active.private)
        assertEquals(listOf(1L), tabs.closePrivate().items.map { it.id })
        val onlyPrivate = Tabs(listOf(Tab(5, private = true)), 5).closePrivate()
        assertFalse(onlyPrivate.active.private)
    }

    @Test fun adRulesMatchDomainsSubdomainsAndExceptions() {
        val filter = AdFilter.parse(
            "! comment\n||ads.example^\n||cdn.example^\$third-party\n@@||good.ads.example^\n" +
                "0.0.0.0 tracker.test # hosts\n127.0.0.1 localhost\nplain.test\n##.banner\n/path/rule\n",
        )
        assertTrue(filter.blocks("ads.example", "site.com"))
        assertTrue(filter.blocks("x.y.ads.example", "site.com"))
        assertFalse(filter.blocks("good.ads.example", "site.com"))
        assertFalse(filter.blocks("notads.example", "site.com"))
        assertTrue(filter.blocks("cdn.example", "site.com"))
        assertFalse(filter.blocks("cdn.example", "www.cdn.example"))
        assertTrue(filter.blocks("tracker.test", "site.com"))
        assertTrue(filter.blocks("plain.test", "site.com"))
        assertFalse(filter.blocks("localhost", "site.com"))
        assertTrue("built-in", filter.blocks("stats.g.doubleclick.net", "site.com"))
        assertEquals("shop.com.sa", AdFilter.site("www.shop.com.sa"))
    }

    @Test fun linksAreClassifiedAndCleaned() {
        assertEquals(Navigation.LOAD, UrlSafety.classify("HTTPS://a.b"))
        assertEquals(Navigation.ASK_EXTERNAL, UrlSafety.classify("tel:123"))
        listOf("intent://x", "magnet:?a", "file:///etc", "javascript:alert(1)", "data:text/html,x", "content://x")
            .forEach { assertEquals(it, Navigation.BLOCK, UrlSafety.classify(it)) }
        assertEquals("https://a.b", UrlSafety.origin("https://A.b/مسار صفحة?q=1"))
        assertEquals("http://a.b:8080", UrlSafety.origin("http://a.b:8080/x"))
        assertNull(UrlSafety.origin("about:blank"))
        assertEquals("https://a.b/p@q", UrlSafety.withoutCredentials("https://user:pw@a.b/p@q"))
        assertEquals("https://a.b/?m=x@y", UrlSafety.withoutCredentials("https://a.b/?m=x@y"))
        assertTrue(UrlSafety.isSuspicious("https://bank.com@evil.test/"))
        assertTrue(UrlSafety.isSuspicious("https://xn--pple-43d.com/"))
        assertFalse(UrlSafety.isSuspicious("https://example.com/a@b"))
    }

    @Test fun cookieExpiryCoversHostAndParentDomains() {
        val expired = UrlSafety.expiredCookies("a=1; __Secure-b=2", "www.example.com")
        assertTrue("a=; Max-Age=0; Path=/" in expired)
        assertTrue("a=; Max-Age=0; Path=/; Domain=example.com" in expired)
        assertTrue("__Secure-b=; Max-Age=0; Path=/; Secure; Domain=www.example.com" in expired)
        assertEquals(6, expired.size)
    }
}
