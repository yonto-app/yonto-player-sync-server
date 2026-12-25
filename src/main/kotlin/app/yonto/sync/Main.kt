package app.yonto.sync

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val config = Config.fromEnvironment()
    if (args.isNotEmpty()) {
        val code = Store(config.database).use { admin(args.toList(), it, ::println) }
        exitProcess(code)
    }
    // The JDK's server goes on without its own threads once one dies of a lack of memory, answering nobody: end instead,
    // so that whatever runs this starts it again. A request's thread, a virtual one, is only that request's.
    Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
        try {
            failure.printStackTrace()
        } finally {
            if (failure is Error && !thread.isVirtual) Runtime.getRuntime().halt(1)
        }
    }
    val server = SyncServer(config).start()
    Runtime.getRuntime().addShutdownHook(Thread { server.close() })
    val mode = if (config.licensingUrl != null) "licence checks against ${config.licensingUrl}" else "no licence checks"
    val accounts = config.accounts?.let { "${it.size} allowed accounts" } ?: "any account may be made"
    val address = config.host?.let { " at $it" } ?: ""
    println("Yonto sync server on port ${server.port}$address, database ${config.database}, replica ${server.store.replica}; $mode; $accounts")
}
