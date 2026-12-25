package ru.serggrad.platform.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

class DatabaseConfig(
    private val url: String,
    private val user: String,
    private val password: String,
    private val maximumPoolSize: Int = 10,
) {
    init {
        require(maximumPoolSize in 1..100) { "DATABASE_POOL_SIZE must be an integer between 1 and 100" }
    }

    fun createDataSource(): HikariDataSource = HikariDataSource(
        HikariConfig().apply {
            poolName = "landlord-db"
            jdbcUrl = url
            username = user
            this.password = this@DatabaseConfig.password
            this.maximumPoolSize = this@DatabaseConfig.maximumPoolSize
            minimumIdle = 1
            connectionTimeout = 5_000
            validationTimeout = 2_000
            addDataSourceProperty("connectTimeout", "5")
            addDataSourceProperty("socketTimeout", "15")
            addDataSourceProperty("tcpKeepAlive", "true")
        },
    )

    fun openConnection(): Connection {
        val properties = Properties().apply {
            setProperty("user", user)
            setProperty("password", password)
            setProperty("connectTimeout", "5")
            setProperty("socketTimeout", "15")
        }
        return DriverManager.getConnection(url, properties)
    }

    companion object {
        fun fromEnvironment(): DatabaseConfig {
            val password = System.getenv("DATABASE_PASSWORD")
            require(!password.isNullOrBlank()) {
                "Set DATABASE_PASSWORD before starting the backend or databaseTest"
            }
            return DatabaseConfig(
                url = System.getenv("DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/platform",
                user = System.getenv("DATABASE_USER") ?: "platform",
                password = password,
                maximumPoolSize = (System.getenv("DATABASE_POOL_SIZE") ?: "10").toIntOrNull()
                    ?: error("DATABASE_POOL_SIZE must be an integer between 1 and 100"),
            )
        }
    }
}
