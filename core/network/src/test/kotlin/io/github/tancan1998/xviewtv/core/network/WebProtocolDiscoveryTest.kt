package io.github.tancan1998.xviewtv.core.network

import org.junit.Assert.*
import org.junit.Test

class WebProtocolDiscoveryTest {
    @Test fun resolvesHashedHomeBundlesOnly() {
        val html = """x.u=e=>({53852:"shared~bundle.Compose~bundle.HomeTimeline~bundle.LoggedInMain",99:"bundle.HomeTimeline",3:"loader.Other"}[e])+({53852:"58eb4ae5eb4c7e31",99:"1234567890abcdef",3:"abcdef0123456789"}[e])+"a.js""""
        val urls = WebProtocolDiscovery.timelineChunks(html)
        assertEquals(2,urls.size)
        assertTrue(urls.first().contains("shared~")); assertTrue(urls.all { it.startsWith("https://abs.twimg.com/") && it.endsWith("a.js") })
    }
    @Test fun discoversRelayModulesAndOnlyAcceptsQueryDescriptors() {
        val root = "https://abs.twimg.com/x-web/x-web/"
        val html = """var entryHref="${root}entry-client-test.js"; ["route-a","../unsafe","route-b"].forEach(function(name){var href="${root}assets/"+name+".js"})"""
        assertEquals("${root}entry-client-test.js", WebProtocolDiscovery.moduleEntry(html))
        assertEquals(listOf("${root}assets/route-a.js", "${root}assets/route-b.js"), WebProtocolDiscovery.preloadedModules(html))
        val js = "params:{id:`query-id`,metadata:{},name:`HomeLatestTimelineQuery`,operationKind:`query`,text:null,providedVariables:{__relay_internal__pv__test:t}}"
        val query = WebProtocolDiscovery.relayOperation(js, "HomeLatestTimelineQuery")!!
        assertEquals("query-id", query.id)
        assertEquals(mapOf("__relay_internal__pv__test" to false), query.providers)
        assertNull(WebProtocolDiscovery.relayOperation(js.replace("`query`", "`mutation`"), "HomeLatestTimelineQuery"))
    }
    @Test fun discoversCurrentQueryAndFlagsFromPreloadedPage() {
        val html = """{key:"request-id{\"__relay_internal__pv__enabled\":true,\"__relay_internal__pv__disabled\":false,\"count\":20}",name:"likesQuery"}"""
        val query = WebProtocolDiscovery.preloadedOperation(html, "likesQuery")!!
        assertEquals("request-id", query.id)
        assertEquals(mapOf("__relay_internal__pv__enabled" to true, "__relay_internal__pv__disabled" to false), query.providers)
        assertNull(WebProtocolDiscovery.preloadedOperation(html, "followingQuery"))
    }
    @Test fun rejectsExecutableOrMissingMappings() {
        assertTrue(WebProtocolDiscovery.timelineChunks("99:\"bundle.HomeTimeline/../../x\"").isEmpty())
        assertTrue(WebProtocolDiscovery.timelineChunks("99:\"bundle.HomeTimeline\"").isEmpty())
    }
}
