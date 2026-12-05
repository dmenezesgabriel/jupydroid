import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import javax.inject.Inject

// AGP's `connected*AndroidTest` uninstalls the app from every attached device when it finishes,
// wiping a physical tablet's unpacked Spaces and sign-ins (ADR-0159). Refuse the task before it
// touches a device whenever a non-emulator serial is online, unless the caller explicitly opts in.
abstract class RefuseConnectedTestOnPhysicalDevice : DefaultTask() {
    @get:Input
    abstract val adbExecutable: Property<String>

    @get:Input
    abstract val allowPhysicalDevice: Property<Boolean>

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun checkAttachedDevices() {
        if (allowPhysicalDevice.get()) return
        val output = ByteArrayOutputStream()
        val result = execOperations.exec {
            commandLine(adbExecutable.get(), "devices")
            standardOutput = output
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) return
        val physicalSerials = output.toString(Charsets.UTF_8.name())
            .lineSequence()
            .drop(1)
            .map { it.trim().split(Regex("\\s+")) }
            .filter { parts -> parts.size >= 2 && parts[1] == "device" && !parts[0].startsWith("emulator-") }
            .map { parts -> parts[0] }
            .toList()
        if (physicalSerials.isEmpty()) return
        throw GradleException(
            "Refusing connected*AndroidTest with physical device(s) attached: $physicalSerials. " +
                "AGP uninstalls com.jupydroid.app from every attached device, wiping Space data and sign-ins " +
                "(ADR-0159). Build with `:app:assembleDebug :app:assembleDebugAndroidTest` and run " +
                "`ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh` instead, or pass " +
                "`-PallowConnectedOnPhysicalDevice=true` to override.",
        )
    }
}

fun resolveAdbExecutable(): String {
    val explicit = providers.gradleProperty("adbExecutable").orNull?.takeIf { it.isNotBlank() }
    if (explicit != null) return explicit
    val localProperties = rootProject.file("local.properties")
    val sdkFromFile = if (localProperties.isFile) {
        Properties().apply { localProperties.inputStream().use(::load) }.getProperty("sdk.dir")
    } else {
        null
    }
    val sdkCandidates = listOfNotNull(
        sdkFromFile,
        providers.environmentVariable("ANDROID_HOME").orNull,
        providers.environmentVariable("ANDROID_SDK_ROOT").orNull,
    )
    return sdkCandidates
        .map { File(it, "platform-tools/adb") }
        .firstOrNull { it.isFile }
        ?.absolutePath
        ?: "adb"
}

val refuseConnectedTestOnPhysicalDevice = tasks.register<RefuseConnectedTestOnPhysicalDevice>(
    "refuseConnectedTestOnPhysicalDevice",
) {
    description = "Refuses connected*AndroidTest when a physical Android device is attached via adb."
    group = "verification"
    adbExecutable.set(resolveAdbExecutable())
    allowPhysicalDevice.set(
        providers.gradleProperty("allowConnectedOnPhysicalDevice").map { it == "true" }.orElse(false),
    )
    outputs.upToDateWhen { false }
}

tasks.matching { it.name.startsWith("connected") && it.name.endsWith("AndroidTest") }.configureEach {
    dependsOn(refuseConnectedTestOnPhysicalDevice)
}
