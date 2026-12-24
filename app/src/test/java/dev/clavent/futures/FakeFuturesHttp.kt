package dev.clavent.futures

import java.net.URLDecoder

class FakeFuturesHttp : Http {
    data class Request(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: String?,
    )

    val requests = mutableListOf<Request>()
    var respond: (Request) -> HttpResponse = { error("Unexpected HTTP request: ${it.method} ${it.url}") }

    override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpResponse {
        val request = Request(method, url, headers, body)
        requests += request
        return respond(request)
    }

    fun param(
        request: Request,
        name: String,
    ): String? {
        val query =
            listOfNotNull(
                request.url.substringAfter('?', "").substringBefore('#'),
                request.body,
            ).filter { it.isNotBlank() }.joinToString("&")
        return query.split('&').firstOrNull { it.substringBefore('=') == name }?.let {
            URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8.name())
        }
    }
}
