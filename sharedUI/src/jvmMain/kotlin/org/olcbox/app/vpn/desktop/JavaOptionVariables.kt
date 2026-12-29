package org.olcbox.app.vpn.desktop

/**
 * The variables a Java machine takes options from, an agent among them, before
 * the program's first line runs. A person's own variable reaches the program
 * started as administrator, so while one is set the app neither asks for
 * administrator rights nor goes on with them.
 *
 * This is a check made by the program itself: it stops the question from being
 * asked. Only a launcher that is not Java could keep the options out of a
 * machine that is already starting.
 */
internal object JavaOptionVariables {
    val NAMES = listOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")

    /**
     * The names that are set for this user: in the person's own variables as
     * the registry holds them ([ofUser]), or in this process's ([ofProcess])
     * with a value the machine's own variables ([ofMachine]) do not give.
     * One an administrator set for the whole machine is the machine's choice.
     */
    fun offending(
        ofProcess: Map<String, String>,
        ofUser: Map<String, String>,
        ofMachine: Map<String, String>,
    ): List<String> = NAMES.filter { name ->
        fun Map<String, String>.value() = entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
            ?.takeIf { it.isNotBlank() }
        ofUser.value() != null || ofProcess.value().let { it != null && it != ofMachine.value() }
    }

    private const val USER_KEY = "HKCU\\Environment"
    private const val MACHINE_KEY = "HKLM\\SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment"

    /** [offending] of this machine now. A value the registry does not give is one that is not set there. */
    suspend fun offendingNow(run: suspend (List<String>) -> String = ::runWindowsCommand): List<String> {
        suspend fun read(key: String): Map<String, String> = NAMES.mapNotNull { name ->
            runCatching { run(listOf("reg", "query", key, "/v", name)) }.getOrNull()
                ?.let { WindowsSystemProxy.parseValue(name, it) }
                ?.let { name to it.data }
        }.toMap()
        return offending(System.getenv(), read(USER_KEY), read(MACHINE_KEY))
    }
}
