import java.time.Instant

fun benchmarkEnvironment(): Map<String, String> = mapOf(
    "capturedAt" to Instant.now().toString(),
    "javaVersion" to System.getProperty("java.version"),
    "javaRuntimeVersion" to System.getProperty("java.runtime.version"),
    "javaVendor" to System.getProperty("java.vendor"),
    "vmName" to System.getProperty("java.vm.name"),
    "kotlinVersion" to KotlinVersion.CURRENT.toString(),
    "osName" to System.getProperty("os.name"),
    "osVersion" to System.getProperty("os.version"),
    "osArch" to System.getProperty("os.arch"),
    "availableProcessors" to Runtime.getRuntime().availableProcessors().toString(),
    "throughputUnit" to "operations per millisecond"
)
