package io.github.nuke.oss.query.scan

import io.github.nuke.oss.query.ClassQuery
import io.github.nuke.oss.query.FieldQuery
import io.github.nuke.oss.query.HostClass
import io.github.nuke.oss.query.HostField
import io.github.nuke.oss.query.HostMethod
import io.github.nuke.oss.query.MethodQuery
import io.github.nuke.oss.query.MethodsQuery
import io.github.nuke.oss.query.Query
import io.github.nuke.oss.query.QueryContext
import io.github.nuke.oss.query.QueryEntry
import io.github.nuke.oss.query.QueryNode
import io.github.nuke.oss.query.QueryStatus
import io.github.nuke.oss.query.UndeclaredQueryException
import io.github.nuke.oss.query.cache.CacheSnapshot
import io.github.nuke.oss.query.resolve.Descriptors
import io.github.nuke.oss.query.resolve.Resolver
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Runs the queries that have no usable cached result. [nodes] must list upstream queries first. Queries that do not
 * depend on each other are handed to the scanner at the same time, while DexKit shares its own worker pool among them.
 */
class QueryRunner(
    private val nodes: List<QueryNode>,
    private val resolver: Resolver,
    /** How many independent queries go to the scanner at once; 1 keeps them strictly one after another. */
    private val workers: Int = minOf(Runtime.getRuntime().availableProcessors().coerceAtLeast(1), MAX_WORKERS),
) {
    init {
        val seen = HashSet<String>()
        for (node in nodes) {
            require(seen.containsAll(node.dependsOn)) { "${node.id} is listed before a query it depends on" }
            require(seen.add(node.id)) { "Duplicate query ${node.id}" }
        }
        require(workers >= 1) { "workers must be at least 1" }
    }

    /** Queries to run for [identity]; null means the host's code could not be identified, so nothing cached counts. */
    fun missing(snapshot: CacheSnapshot, identity: String?): List<QueryNode> {
        val trusted = identity != null && identity == snapshot.identity
        val missing = HashSet<String>()
        return nodes.filter { node ->
            val entry = snapshot.entries[node.id]
            val stale = !trusted || entry == null || entry.version != node.query.version || entry.status == QueryStatus.PENDING ||
                node.dependsOn.any { it in missing }
            if (stale) missing += node.id
            stale
        }
    }

    /**
     * An entry for every node: cached ones as they are, the others from a scan. A failing query affects only itself and
     * its dependents. A scanner that cannot be opened ends the run, because that says nothing about the queries.
     */
    fun run(
        snapshot: CacheSnapshot,
        identity: String?,
        scanner: () -> Scanner,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Map<String, QueryEntry> {
        val missing = missing(snapshot, identity).mapTo(HashSet()) { it.id }
        val results = ConcurrentHashMap<String, QueryEntry>()
        for (node in nodes) if (node.id !in missing) results[node.id] = snapshot.entries.getValue(node.id)
        var done = 0
        progress(done, missing.size)
        if (missing.isEmpty()) return ordered(results)

        val pending = nodes.filter { it.id in missing }
        val levels = levels(pending)
        var opened: Scanner? = null
        var pool: ExecutorService? = null
        try {
            val shared = if (pending.any { !reflective(it.query) }) scanner().also { opened = it } else null
            val concurrent = workers > 1 && levels.any { it.size > 1 }
            if (concurrent) {
                pool = Executors.newFixedThreadPool(workers) { runnable -> Thread(runnable, "nuke-query").apply { isDaemon = true } }
            }
            val completion = pool?.let { ExecutorCompletionService<Pair<String, QueryEntry>>(it) }
            for (level in levels) {
                if (completion == null || level.size == 1) {
                    for (node in level) {
                        results[node.id] = entry(node, results, shared)
                        progress(++done, missing.size)
                    }
                } else {
                    for (node in level) completion.submit(Callable { node.id to entry(node, results, shared) })
                    repeat(level.size) {
                        val finished = try {
                            completion.take().get()
                        } catch (e: ExecutionException) {
                            val cause = e.cause ?: e
                            if (cause is VirtualMachineError) throw cause
                            throw cause
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw e
                        }
                        results[finished.first] = finished.second
                        progress(++done, missing.size)
                    }
                }
            }
        } finally {
            pool?.let {
                it.shutdownNow()
                try {
                    it.awaitTermination(SHUTDOWN_SECONDS, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            opened?.close()
        }
        return ordered(results)
    }

    /** Missing nodes grouped so that every node of a level only depends on cached nodes or earlier levels. */
    private fun levels(pending: List<QueryNode>): List<List<QueryNode>> {
        val depth = HashMap<String, Int>()
        val levels = ArrayList<MutableList<QueryNode>>()
        for (node in pending) {
            val at = node.dependsOn.mapNotNull { depth[it] }.maxOrNull()?.plus(1) ?: 0
            depth[node.id] = at
            while (levels.size <= at) levels.add(mutableListOf())
            levels[at].add(node)
        }
        return levels
    }

    private fun entry(node: QueryNode, results: Map<String, QueryEntry>, scanner: Scanner?): QueryEntry {
        val query = node.query
        val failed = node.dependsOn.firstOrNull { results.getValue(it).status != QueryStatus.OK }
        return when {
            failed != null -> QueryEntry(query.version, QueryStatus.DEPENDENCY_FAILED, cause = failed)
            query is HostClass -> reflect(query, query.className) { resolver.resolve(query, emptyList()) }
            query is HostMethod -> reflect(query, "${query.className}: ${query.signature}") { resolver.candidates(query) }
            query is HostField -> reflect(query, "${query.className}: ${query.declaration}") { resolver.candidates(query) }
            else -> scan(node, checkNotNull(scanner), results)
        }
    }

    private fun reflective(query: Query): Boolean = query is HostClass || query is HostMethod || query is HostField

    private fun ordered(results: Map<String, QueryEntry>): Map<String, QueryEntry> {
        val ordered = LinkedHashMap<String, QueryEntry>(nodes.size)
        for (node in nodes) ordered[node.id] = results.getValue(node.id)
        return ordered
    }

    private inline fun reflect(query: Query, wanted: String, candidates: () -> List<Any>): QueryEntry = try {
        val count = candidates().size
        when (count) {
            0 -> QueryEntry(query.version, QueryStatus.NOT_FOUND, cause = wanted)
            1 -> QueryEntry(query.version, QueryStatus.OK)
            else -> QueryEntry(query.version, QueryStatus.AMBIGUOUS, count = count)
        }
    } catch (e: ReflectiveOperationException) {
        QueryEntry(query.version, QueryStatus.NOT_FOUND, cause = e.toString())
    }

    private fun scan(node: QueryNode, scanner: Scanner, results: Map<String, QueryEntry>): QueryEntry {
        val query = node.query
        val found = try {
            scanner.find(query, Context(node, results)).distinct()
        } catch (t: Throwable) {
            if (t is VirtualMachineError) throw t
            return QueryEntry(query.version, QueryStatus.ERROR, cause = t.toString())
        }
        val expected = if (query is MethodsQuery) query.count else 1..1
        if (found.size < expected.first) return QueryEntry(query.version, QueryStatus.NOT_FOUND, count = found.size)
        if (found.size > expected.last) return QueryEntry(query.version, QueryStatus.AMBIGUOUS, count = found.size)
        return try {
            resolver.resolve(query, found)
            QueryEntry(query.version, QueryStatus.OK, found)
        } catch (e: ReflectiveOperationException) {
            QueryEntry(query.version, QueryStatus.RESOLVE_FAILED, cause = e.toString())
        }
    }

    private inner class Context(private val node: QueryNode, private val results: Map<String, QueryEntry>) : QueryContext {
        override fun className(query: ClassQuery): String = Descriptors.className(result(query))
        override fun descriptor(query: MethodQuery): String = result(query)
        override fun descriptor(query: FieldQuery): String = result(query)
        override fun ownerOf(query: MethodQuery): String = Descriptors.member(result(query)).owner
        override fun parametersOf(query: MethodQuery): List<String> = Descriptors.member(result(query)).parameters.orEmpty()
        override fun returnTypeOf(query: MethodQuery): String = Descriptors.member(result(query)).type

        override fun nameOf(query: MethodQuery): String = Descriptors.member(result(query)).name
        override fun superclassOf(query: HostClass): String {
            declared(query)
            return checkNotNull((resolver.resolve(query, emptyList()).single() as Class<*>).superclass) { "${query.className} extends nothing" }.name
        }

        private fun result(query: Query): String = results.getValue(declared(query)).result.single()

        private fun declared(query: Query): String {
            val id = nodes.firstOrNull { it.query === query }?.id
            if (id == null || id !in node.dependsOn) {
                throw UndeclaredQueryException("${node.id} uses ${id ?: query.javaClass.name} without @DependsOn")
            }
            return id
        }
    }

    private companion object {
        const val MAX_WORKERS = 4

        /** How long the run waits for workers to stop before closing the scanner, so none uses it after. */
        const val SHUTDOWN_SECONDS = 5L
    }
}
