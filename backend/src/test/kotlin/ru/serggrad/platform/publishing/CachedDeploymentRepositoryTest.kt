package ru.serggrad.platform.publishing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import ru.serggrad.platform.api.Deployment
import java.sql.SQLException
import kotlin.test.*

class CachedDeploymentRepositoryTest {
    @Test
    fun `repeated lookups share positive and negative entries`() = runBlocking {
        val repository = MemoryRepository()
        val first = deployment("first")
        repository.publish(first)
        val cached = CachedDeploymentRepository(repository)

        repeat(30) { assertEquals(first, cached.active("project")) }
        repeat(30) { assertNull(cached.active("missing")) }
        assertEquals(2, repository.reads)
    }

    @Test
    fun `publication and rollback invalidate immediately including a cached missing site`() = runBlocking {
        val repository = MemoryRepository()
        val cached = CachedDeploymentRepository(repository)
        val first = deployment("first")
        val second = deployment("second")

        assertNull(cached.active("project"))
        cached.publish(first)
        assertEquals(first, cached.active("project"))
        cached.publish(second)
        assertEquals(second, cached.active("project"))
        assertEquals(first, cached.activate("project", first.id))
        assertEquals(first, cached.active("project"))
        assertEquals(4, repository.reads)
    }

    @Test
    fun `entry expires even when it is accessed repeatedly`() = runBlocking {
        var now = 0L
        val repository = MemoryRepository()
        val cached = CachedDeploymentRepository(repository, ttlNanos = 100, nanoTime = { now })
        val first = deployment("first")
        val second = deployment("second")
        repository.publish(first)
        assertEquals(first, cached.active("project"))
        repository.publish(second)

        now = 99
        assertEquals(first, cached.active("project"))
        now = 100
        assertEquals(second, cached.active("project"))
        assertEquals(2, repository.reads)
    }

    @Test
    fun `least recently used entry is evicted and misses also count towards capacity`() = runBlocking {
        val repository = MemoryRepository()
        val cached = CachedDeploymentRepository(repository, maxEntries = 2)
        cached.active("a")
        cached.active("b")
        cached.active("a")
        cached.active("c")
        assertEquals(3, repository.reads)
        cached.active("a")
        assertEquals(3, repository.reads)
        cached.active("b")
        assertEquals(4, repository.reads)
    }

    @Test
    fun `simultaneous cold lookups use one repository read`() = runBlocking {
        withTimeout(5_000) {
            val repository = MemoryRepository()
            val first = deployment("first")
            repository.publish(first)
            val releaseRead = CompletableDeferred<Unit>()
            repository.beforeRead = { releaseRead.await() }
            val cached = CachedDeploymentRepository(repository)
            val reads = List(30) { async(start = CoroutineStart.UNDISPATCHED) { cached.active("project") } }
            assertEquals(1, repository.reads)
            releaseRead.complete(Unit)
            assertEquals(List(30) { first }, reads.awaitAll())
            assertEquals(1, repository.reads)
        }
    }

    @Test
    fun `in flight lookup cannot put an old version back after publication`() = runBlocking {
        withTimeout(5_000) {
            val repository = MemoryRepository()
            val first = deployment("first")
            val second = deployment("second")
            repository.publish(first)
            val releaseRead = CompletableDeferred<Unit>()
            repository.beforeRead = { releaseRead.await() }
            val cached = CachedDeploymentRepository(repository)

            val read = async(start = CoroutineStart.UNDISPATCHED) { cached.active("project") }
            val write = async(start = CoroutineStart.UNDISPATCHED) { cached.publish(second) }
            assertFalse(write.isCompleted)
            releaseRead.complete(Unit)
            assertEquals(first, read.await())
            write.await()
            assertEquals(second, cached.active("project"))
        }
    }

    @Test
    fun `failed load is retried and an uncertain write outcome invalidates the cache`() = runBlocking {
        val repository = MemoryRepository()
        val first = deployment("first")
        val second = deployment("second")
        repository.publish(first)
        val cached = CachedDeploymentRepository(repository)
        repository.beforeRead = { throw SQLException("Database unavailable") }
        assertFailsWith<SQLException> { cached.active("project") }
        repository.beforeRead = null
        assertEquals(first, cached.active("project"))

        repository.afterWrite = { throw SQLException("Connection lost after commit") }
        assertFailsWith<SQLException> { cached.publish(second) }
        assertEquals(second, cached.active("project"))
        assertFailsWith<SQLException> { cached.activate("project", first.id) }
        assertEquals(first, cached.active("project"))
    }

    @Test
    fun `cancellation after a write still invalidates the cache`() = runBlocking {
        val repository = MemoryRepository()
        val first = deployment("first")
        val second = deployment("second")
        repository.publish(first)
        val cached = CachedDeploymentRepository(repository)
        assertEquals(first, cached.active("project"))
        repository.afterWrite = { throw CancellationException("Request cancelled after commit") }
        assertFailsWith<CancellationException> { cached.publish(second) }
        assertEquals(second, cached.active("project"))
    }

    private fun deployment(id: String) = Deployment(id, "project", "2026-12-25T00:00:00Z", 1, 10)

    private class MemoryRepository : DeploymentRepository {
        private val versions = mutableMapOf<String, Deployment>()
        private val publications = mutableMapOf<String, Deployment>()
        var reads = 0
        var beforeRead: (suspend () -> Unit)? = null
        var afterWrite: (() -> Unit)? = null

        override suspend fun storedIds() = versions.keys.toSet()

        override suspend fun deleteVersion(projectId: String, deploymentId: String): Boolean {
            if (publications[projectId]?.id == deploymentId) throw PublishingException(409, "ACTIVE_DEPLOYMENT", "Active version")
            if (findById(projectId, deploymentId) == null) return false
            return versions.remove(deploymentId) != null
        }

        override suspend fun deleteProject(projectId: String): Boolean {
            publications.remove(projectId)
            return versions.entries.removeIf { it.value.projectId == projectId }
        }

        override suspend fun publish(deployment: Deployment) {
            versions[deployment.id] = deployment
            publications[deployment.projectId] = deployment
            afterWrite?.invoke()
        }

        override suspend fun active(projectId: String): Deployment? {
            reads++
            val snapshot = publications[projectId]
            beforeRead?.invoke()
            return snapshot
        }

        override suspend fun history(projectId: String) = versions.values
            .filter { it.projectId == projectId }
            .map { it.version(publications[projectId]?.id == it.id) }

        override suspend fun findById(projectId: String, deploymentId: String) = versions[deploymentId]?.takeIf { it.projectId == projectId }

        override suspend fun activate(projectId: String, deploymentId: String): Deployment? {
            val deployment = findById(projectId, deploymentId) ?: return null
            publications[projectId] = deployment
            afterWrite?.invoke()
            return deployment
        }
    }
}
