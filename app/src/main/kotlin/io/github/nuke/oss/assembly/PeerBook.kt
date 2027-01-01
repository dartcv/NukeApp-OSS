package io.github.nuke.oss.assembly

import io.github.nuke.oss.capability.Audience
import io.github.nuke.oss.capability.client.Caller
import io.github.nuke.oss.capability.client.CapResult
import io.github.nuke.oss.capability.client.DynamicCapabilityClient
import io.github.nuke.oss.ui.bridge.BridgeError
import org.json.JSONObject

/** The user's friends and groups, for the settings page to choose from. Blocks. */
internal class PeerBook(private val client: DynamicCapabilityClient) {
    fun read(): List<Map<String, Any?>> = all("contact.list_friends", "friends", group = false) + all("group.list", "groups", group = true)

    private fun all(capability: String, field: String, group: Boolean): List<Map<String, Any?>> {
        val found = LinkedHashMap<String, Map<String, Any?>>()
        var offset = 0
        while (true) {
            val answer = when (val result = client.callJson(capability, JSONObject().put("offset", offset).put("limit", PAGE), Caller.WebUi).execute()) {
                is CapResult.Ok -> result.value
                is CapResult.Err -> throw BridgeError(result.error.code.name, result.error.message)
            }
            val page = answer.getJSONArray(field)
            for (index in 0 until page.length()) {
                val entry = page.getJSONObject(index)
                val id = entry.getJSONObject("peer").getString("id")
                val avatarUrl = (entry.opt("avatarUrl") as? String)?.takeIf { it.isNotBlank() }
                found[id] = mapOf(
                    "id" to id, "name" to entry.getString("name"), "group" to group,
                    "streakDays" to entry.optInt("streakDays"), "avatarUrl" to avatarUrl,
                )
            }
            offset += page.length()
            if (page.length() == 0 || offset >= answer.getInt("total")) return found.values.toList()
        }
    }

    private companion object {
        const val PAGE = 500
    }
}

/** Pictures of friends and groups for the picker, fetched from Douyin's own servers as data URLs and cached. */
internal object PeerAvatars {
    private const val MAX_BATCH = 16
    private const val MAX_URL = 2048
    private const val MAX_CACHED = 128
    private const val SCHEMA =
        """{"type":"object","properties":{"urls":{"type":"array","maxItems":16,"items":{"type":"string","maxLength":2048}}},"required":["urls"],"additionalProperties":false}"""
    private val cache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > MAX_CACHED
    }

    val endpoint: Endpoint = Endpoint(false, Audience.UI_ONLY, "", SCHEMA) { input ->
        val urls = input.optJSONArray("urls") ?: throw IllegalArgumentException("urls must be a list")
        require(urls.length() <= MAX_BATCH) { "At most $MAX_BATCH urls at once" }
        val found = LinkedHashMap<String, String>()
        for (index in 0 until urls.length()) {
            val url = urls.opt(index) as? String ?: throw IllegalArgumentException("urls must hold strings")
            if (url.length > MAX_URL) continue
            val data = synchronized(cache) { cache[url] } ?: AccountCard.picture(url)?.also { synchronized(cache) { cache[url] = it } } ?: continue
            found[url] = data
        }
        mapOf("avatars" to found)
    }
}
