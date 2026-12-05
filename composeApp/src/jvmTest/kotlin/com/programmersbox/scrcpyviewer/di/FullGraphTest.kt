package com.programmersbox.scrcpyviewer.di

import com.programmersbox.scrcpyviewer.FakeAdbClient
import com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment
import com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig
import com.programmersbox.scrcpyviewer.update.FakeUpdateBackend
import kotlinx.coroutines.cancel
import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.context.stopKoin
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The whole app graph, as Main.kt starts it: every definition resolves, and every `@KoinViewModel` in the sources has
 * one. Each feature module declares its own Koin module; one that AppModule doesn't include fails the second test
 * (the compile-time check can't see a module that nothing includes).
 */
class FullGraphTest {
    private lateinit var home: Path
    private lateinit var koin: Koin

    @BeforeTest
    fun start() {
        home = Files.createTempDirectory("full-graph")
        koin = startAppKoin(
            home,
            adbClientFactory = { FakeAdbClient() },
            updateBackend = FakeUpdateBackend(),
            emulatorEnvironment = fakeEmulatorEnvironment(home),
            telemetryConfig = TelemetryConfig.Disabled,
        )
    }

    @AfterTest
    fun stop() {
        koin.get<AppScope>().cancel()
        stopKoin()
        home.toFile().deleteRecursively()
    }

    @OptIn(KoinInternalApi::class)
    private fun definedTypes() = koin.instanceRegistry.instances.values.map { it.beanDefinition }.distinct()

    @Test
    fun everyDefinitionResolves() {
        val failures = definedTypes().mapNotNull { def ->
            runCatching { koin.get<Any>(def.primaryType, def.qualifier) }
                .exceptionOrNull()
                ?.let { "${def.primaryType.qualifiedName}: ${it::class.simpleName}: ${it.message}" }
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun everyKoinViewModelIsInTheGraph() {
        val viewModels = koinViewModelsInSources()
        // The scan itself works: the app has view models in at least the app and two feature modules.
        assertTrue(viewModels.size >= 8, "found only $viewModels")
        val defined = definedTypes().mapNotNull { it.primaryType.qualifiedName }.toSet()
        assertEquals(emptyList(), viewModels.filter { it !in defined }, "@KoinViewModels with no definition")
        for (name in viewModels) koin.get<Any>(Class.forName(name).kotlin)
    }

    /** Fully qualified names of the `@KoinViewModel` classes in every module's main sources. */
    private fun koinViewModelsInSources(): List<String> {
        // Gradle runs a module's tests in its project directory.
        val root = Path.of(System.getProperty("user.dir")).parent
        val annotated = Regex("""@KoinViewModel\s+(?:public\s+)?class\s+(\w+)""")
        return listOf("composeApp", "core", "feature").map(root::resolve).filter { it.isDirectory() }
            .flatMap { dir -> dir.walk().filter { it.extension == "kt" && "/src/jvmMain/" in it.toString() }.toList() }
            .flatMap { file ->
                val text = file.readText()
                val pkg = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)
                annotated.findAll(text).map { "$pkg.${it.groupValues[1]}" }.toList()
            }
            .sorted()
    }
}
