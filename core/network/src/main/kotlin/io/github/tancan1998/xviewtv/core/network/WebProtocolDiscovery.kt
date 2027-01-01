package io.github.tancan1998.xviewtv.core.network

/** Parse data only, never evaluate executable web code. Resolve current hashed timeline bundles. */
object WebProtocolDiscovery {
    private const val MODULE_ROOT = "https://abs.twimg.com/x-web/x-web/"
    private val moduleName = Regex("[A-Za-z0-9_-]{1,100}")
    private val quoted = Regex("[\"'`]([A-Za-z0-9_-]+)[\"'`]")

    internal fun moduleEntry(html: String): String? =
        Regex("${Regex.escape(MODULE_ROOT)}entry-client-[A-Za-z0-9_-]+\\.js").find(html)?.value

    internal fun preloadedModules(html: String): List<String> {
        val list = Regex("(\\[[^\\[\\]\\r\\n]{1,4000}\\])\\.forEach\\(function\\(name\\)\\s*\\{\\s*var href=[\"']${Regex.escape(MODULE_ROOT)}assets/")
            .find(html)?.groupValues?.get(1) ?: return emptyList()
        return quoted.findAll(list).map { "${MODULE_ROOT}assets/${it.groupValues[1]}.js" }.distinct().take(64).toList()
    }

    internal fun moduleImports(js: String): List<String> =
        Regex("(?:from|import)\\s*[\"'`]\\./assets/([A-Za-z0-9_-]+)\\.js[\"'`]").findAll(js)
            .map { it.groupValues[1] }.filter(moduleName::matches).distinct()
            .map { "${MODULE_ROOT}assets/$it.js" }.take(12).toList()

    internal data class RelayOperation(val id: String, val name: String, val providers: Map<String, Boolean>)

    internal fun preloadedOperation(html: String, name: String): RelayOperation? {
        require(moduleName.matches(name))
        val key = Regex("key:(\"[A-Za-z0-9_-]+\\{(?:\\\\.|[^\"\\\\]){0,12000}\"),name:\"$name\"").find(html)
            ?.groupValues?.get(1) ?: return null
        val value = org.json.JSONArray("[$key]").getString(0)
        val id = value.substringBefore('{')
        val variables = org.json.JSONObject(value.substring(id.length))
        val providers = variables.keys().asSequence().filter { it.startsWith("__relay_internal__pv__") }
            .mapNotNull { key -> (variables.opt(key) as? Boolean)?.let { key to it } }.toMap()
        return RelayOperation(id, name, providers)
    }

    internal fun relayOperation(js: String, name: String, kind: String = "query"): RelayOperation? {
        require(moduleName.matches(name))
        require(kind == "query" || kind == "mutation") { "Unsupported relay operation kind" }
        val params = Regex("params:\\{id:[\"'`]([A-Za-z0-9_-]+)[\"'`],metadata:\\{[^}]*\\},name:[\"'`]$name[\"'`],operationKind:[\"'`]$kind[\"'`],text:null(?:,providedVariables:\\{([^}]*)\\})?\\}")
            .find(js) ?: return null
        val providers = Regex("(__relay_internal__pv__[a-zA-Z0-9_]+):").findAll(params.groupValues[2])
            .associate { val key = it.groupValues[1]; key to (key == "__relay_internal__pv__xclientsfeaturesappviewerisloggedinrelayprovider") }
        return RelayOperation(params.groupValues[1], name, providers)
    }

    fun timelineChunks(html: String): List<String> = operationChunks(html, "HomeLatestTimeline")

    fun operationChunks(html: String, operation: String): List<String> {
        val bundles = when (operation) {
            "HomeLatestTimeline" -> listOf("HomeTimeline")
            "SearchTimeline" -> listOf("SearchTimeline", "Search")
            "Following" -> listOf("UserLists", "Following", "Profile")
            "Likes", "UserMedia", "UserTweets" -> listOf("Profile", "UserProfile")
            "FavoriteTweet", "UnfavoriteTweet" -> listOf("Favorite", "Tweet")
            else -> emptyList()
        }
        val pairs = Regex("([0-9]{1,6}):\"([^\"]{1,240})\"").findAll(html).map { it.groupValues[1] to it.groupValues[2] }.toList()
        val hashes = pairs.filter { it.second.matches(Regex("[a-f0-9]{16,20}")) }.toMap()
        return pairs.filter { (_, name) -> bundles.any { name.contains(it) } && !name.startsWith("loader.") }
            .mapNotNull { (id, name) ->
                val hash = hashes[id] ?: return@mapNotNull null
                if (!name.matches(Regex("[A-Za-z0-9_.~-]+"))) return@mapNotNull null
                "https://abs.twimg.com/responsive-web/client-web/$name.${hash}a.js"
            }.distinct().sortedBy { if (it.contains("shared~bundle")) 0 else 1 }.take(6)
    }
}
