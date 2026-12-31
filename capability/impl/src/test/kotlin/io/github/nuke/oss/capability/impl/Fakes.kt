package io.github.nuke.oss.capability.impl

import io.github.nuke.oss.capability.Capability
import io.github.nuke.oss.capability.Event
import io.github.nuke.oss.capability.client.Call
import io.github.nuke.oss.capability.client.CallOptions
import io.github.nuke.oss.capability.client.Caller
import io.github.nuke.oss.capability.client.CapabilityClient
import io.github.nuke.oss.capability.client.ErrorCode
import io.github.nuke.oss.capability.client.EventSubscription
import io.github.nuke.oss.capability.spi.HandlerContext
import io.github.nuke.oss.capability.spi.Reply
import io.github.nuke.oss.generated.capability.impl.GeneratedHandlers
import io.github.nuke.oss.generated.query.GeneratedQueries
import io.github.nuke.oss.host.service.Account
import io.github.nuke.oss.host.service.HostServices
import io.github.nuke.oss.host.service.ImSession
import io.github.nuke.oss.query.MethodsQuery
import io.github.nuke.oss.query.Query
import io.github.nuke.oss.query.QueryResults
import io.github.nuke.oss.query.SingleClassQuery
import io.github.nuke.oss.query.SingleFieldQuery
import io.github.nuke.oss.query.SingleMethodQuery
import io.github.nuke.oss.query.UndeclaredQueryException
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method

class FakeHost(var im: ImSession? = ImSession("5", Any()), var account: Account? = Account("5", null, emptyList())) : HostServices {
    override fun account() = account
    override fun im() = im
    var files: File? = null
    override fun folder(name: String) = File(checkNotNull(files), name).apply { mkdirs() }
}

/**
 * [found] are the results of the queries that this Douyin has: a Class, a Method, a Constructor, a Field or a List of Methods.
 * [owner], the id of a capability or an event, gets only what its class declares, as from the real results.
 */
class FakeQueries(private val found: Map<out Query, Any>, private val owner: String? = null) : QueryResults {
    override fun isAvailable(query: Query) = declared(query) in found
    override fun clazz(query: SingleClassQuery) = result(query) as Class<*>
    override fun method(query: SingleMethodQuery) = result(query) as Method
    override fun constructor(query: SingleMethodQuery) = result(query) as Constructor<*>
    override fun executable(query: SingleMethodQuery) = result(query) as Executable
    override fun field(query: SingleFieldQuery) = result(query) as Field
    @Suppress("UNCHECKED_CAST")
    override fun methods(query: MethodsQuery) = result(query) as List<Method>

    private fun result(query: Query): Any = checkNotNull(found[declared(query)])

    private fun declared(query: Query): Query {
        if (owner != null && IDS.getValue(query) !in NEEDS.getValue(owner)) {
            throw UndeclaredQueryException("$owner uses ${IDS[query]} without declaring it")
        }
        return query
    }

    private companion object {
        val IDS = GeneratedQueries.nodes.associate { it.query to it.id }
        val NEEDS = (GeneratedHandlers.handlers.map { it.id to it.needs } + GeneratedHandlers.sources.map { it.id to it.needs })
            .associate { (id, needs) -> id to (needs.queries + needs.optionalQueries).toSet() }
    }
}

fun methodOf(type: Class<*>, name: String): Method = type.declaredMethods.single { it.name == name && !it.isSynthetic }

class FakeContext : HandlerContext {
    override val caller: Caller = Caller.System
    override var isCanceled = false
    override val caps = object : CapabilityClient {
        override fun <Q : Any, R : Any> newCall(capability: Capability<Q, R>, request: Q, options: CallOptions): Call<R> = error("unused")
        override fun <E : Any> subscribe(event: Event<E>, listener: (E) -> Unit): EventSubscription = error("unused")
    }
}

class RecordingReply<R : Any> : Reply<R> {
    val log = mutableListOf<String>()
    var value: R? = null

    override fun ok(value: R) {
        this.value = value
        log += "ok"
    }

    override fun err(code: ErrorCode, message: String, retryable: Boolean) {
        log += "$code $retryable"
    }

    override fun hostRejected(hostCode: Int, message: String, retryable: Boolean) {
        log += "rejected $hostCode $message"
    }

    override fun fail(error: Throwable) {
        log += "fail ${error.javaClass.simpleName}"
    }
}
