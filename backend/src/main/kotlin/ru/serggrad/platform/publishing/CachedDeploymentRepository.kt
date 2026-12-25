package ru.serggrad.platform.publishing

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.serggrad.platform.api.Deployment
import java.util.concurrent.TimeUnit

class CachedDeploymentRepository(
    private val delegate: DeploymentRepository,
    private val maxEntries: Int = 1024,
    private val ttlNanos: Long = TimeUnit.SECONDS.toNanos(30),
    private val nanoTime: () -> Long = System::nanoTime,
) : DeploymentRepository by delegate {
    private data class Entry(val deployment: Deployment?, val loadedAt: Long)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private val locks = Array(64) { Mutex() }

    init {
        require(maxEntries > 0) { "Cache capacity must be positive" }
        require(ttlNanos > 0) { "Cache lifetime must be positive" }
    }

    override suspend fun active(projectId: String): Deployment? = lockFor(projectId).withLock {
        val cached = synchronized(entries) { entries[projectId] }
        if (cached != null && nanoTime() - cached.loadedAt < ttlNanos) {
            return@withLock cached.deployment
        }
        val deployment = delegate.active(projectId)
        synchronized(entries) {
            entries[projectId] = Entry(deployment, nanoTime())
            if (entries.size > maxEntries) {
                val iterator = entries.entries.iterator()
                iterator.next()
                iterator.remove()
            }
        }
        deployment
    }

    override suspend fun publish(deployment: Deployment) = lockFor(deployment.projectId).withLock {
        try {
            delegate.publish(deployment)
        } finally {
            invalidate(deployment.projectId)
        }
    }

    override suspend fun activate(projectId: String, deploymentId: String): Deployment? = lockFor(projectId).withLock {
        try {
            delegate.activate(projectId, deploymentId)
        } finally {
            invalidate(projectId)
        }
    }

    override suspend fun deleteVersion(projectId: String, deploymentId: String): Boolean = lockFor(projectId).withLock {
        try {
            delegate.deleteVersion(projectId, deploymentId)
        } finally {
            invalidate(projectId)
        }
    }

    override suspend fun deleteProject(projectId: String): Boolean = lockFor(projectId).withLock {
        try {
            delegate.deleteProject(projectId)
        } finally {
            invalidate(projectId)
        }
    }

    private fun invalidate(projectId: String) {
        synchronized(entries) { entries.remove(projectId) }
    }

    private fun lockFor(projectId: String): Mutex = locks[(projectId.hashCode() and Int.MAX_VALUE) % locks.size]
}
