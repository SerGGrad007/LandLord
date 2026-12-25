package ru.serggrad.platform.database

import org.junit.jupiter.api.Tag
import java.sql.Connection
import java.sql.SQLException
import kotlin.test.*

@Tag("database")
class DatabasePoolTest {
    @Test
    fun `closing a connection returns it to the pool and resets transaction state`() {
        val database = DatabaseConfig.fromEnvironment().createDataSource()
        database.use {
            val firstPid = database.connection.use { connection ->
                connection.autoCommit = false
                backendPid(connection)
            }
            assertEquals(0, checkNotNull(database.hikariPoolMXBean).activeConnections)
            database.connection.use { connection ->
                assertTrue(connection.autoCommit)
                assertEquals(firstPid, backendPid(connection))
            }
        }
        assertTrue(database.isClosed)
        assertFailsWith<SQLException> { database.connection }
    }

    private fun backendPid(connection: Connection): Int = connection.createStatement().use { statement ->
        statement.executeQuery("SELECT pg_backend_pid()").use { rows ->
            check(rows.next())
            rows.getInt(1)
        }
    }
}
