package com.programmersbox.scrcpyviewer.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.programmersbox.scrcpyviewer.FakeAdbClient
import com.programmersbox.scrcpyviewer.fakeEmulatorEnvironment
import com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig
import com.programmersbox.scrcpyviewer.update.FakeUpdateBackend
import kotlinx.coroutines.cancel
import org.koin.core.Koin
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.Qualifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.readText
import kotlin.io.path.walk
import kotlin.reflect.KClass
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

    /** Holds every view model the tests resolve, as a screen would, so stop() clears them and their scopes end. */
    private val viewModelStore = ViewModelStore()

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
        viewModelStore.clear()
        koin.get<AppScope>().cancel()
        stopKoin()
        home.toFile().deleteRecursively()
    }

    /** Resolves [type]; a view model goes into [viewModelStore] (one per type and qualifier) instead of leaking. */
    private fun resolve(type: KClass<*>, qualifier: Qualifier? = null): Any {
        if (!ViewModel::class.java.isAssignableFrom(type.java)) return koin.get(type, qualifier)
        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T = koin.get(modelClass, qualifier)
        }
        @Suppress("UNCHECKED_CAST")
        return ViewModelProvider.create(viewModelStore, factory)["${type.qualifiedName}:${qualifier?.value}", type as KClass<ViewModel>]
    }

    @Test
    fun resolvedViewModelsAreClearedAfterTheTest() {
        val viewModelTypes = definedTypes().map { it.primaryType }.filter { ViewModel::class.java.isAssignableFrom(it.java) }
        assertTrue(viewModelTypes.isNotEmpty(), "the graph has view models")
        var closed = 0
        for (type in viewModelTypes) (resolve(type) as ViewModel).addCloseable { closed++ }
        viewModelStore.clear()
        assertEquals(viewModelTypes.size, closed)
    }

    @OptIn(KoinInternalApi::class)
    private fun definedTypes() = koin.instanceRegistry.instances.values.map { it.beanDefinition }.distinct()

    @Test
    fun everyDefinitionResolves() {
        val failures = definedTypes().mapNotNull { def ->
            runCatching { resolve(def.primaryType, def.qualifier) }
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
        for (name in viewModels) resolve(Class.forName(name).kotlin)
    }

    @Test
    fun everyInjectionSiteResolves() {
        // The modules without the Koin compiler plugin (scrcpy.koin) get no compile-time check of their call sites.
        val sites = injectedTypesInSources()
        assertTrue(sites.size >= 40, "found only $sites")
        val failures = sites.mapNotNull { (type, where) ->
            runCatching { resolve(Class.forName(type).kotlin) }
                .exceptionOrNull()
                ?.let { "$type ($where): ${it::class.simpleName}: ${it.message}" }
        }
        assertEquals(emptyList(), failures)
    }

    /** Every module's main Kotlin files: path, text and package. */
    private fun mainSources(): List<Triple<Path, String, String>> {
        // Gradle runs a module's tests in its project directory.
        val root = Path.of(System.getProperty("user.dir")).parent
        val packageLine = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
        return listOf("composeApp", "core", "feature").map(root::resolve).filter { it.isDirectory() }
            .flatMap { dir ->
                // Forward slashes on every OS: Windows paths use backslashes.
                dir.walk().filter { it.extension == "kt" && "/src/jvmMain/" in it.invariantSeparatorsPathString }.toList()
            }
            .map { file ->
                val text = file.readText()
                Triple(file, text, packageLine.find(text)?.groupValues?.get(1).orEmpty())
            }
    }

    /** Fully qualified names of the `@KoinViewModel` classes in every module's main sources. */
    private fun koinViewModelsInSources(): List<String> {
        // Other annotations and modifiers may sit between the annotation and `class`.
        val annotated = Regex("""@KoinViewModel(?:\s+@\w+(?:\([^)]*\))?)*\s+(?:\w+\s+)*class\s+(\w+)""")
        return mainSources().flatMap { (_, text, pkg) -> annotated.findAll(text).map { "$pkg.${it.groupValues[1]}" }.toList() }
            .sorted()
    }

    /**
     * The types `koinInject<T>()`, `x: T = koinInject()` and `koin.get<T>()` ask for in every module's main sources,
     * fully qualified through the file's imports or its package, each with the file that asks.
     */
    private fun injectedTypesInSources(): Set<Pair<String, String>> {
        val sites = listOf(
            Regex("""koinInject<([\w.]+)"""),
            Regex(""":\s*([\w.]+)(?:<[^=]*>)?\s*=\s*koinInject\("""),
            Regex("""\bkoin\.get<([\w.]+)"""),
        )
        val importLine = Regex("""^import\s+([\w.]+)""", RegexOption.MULTILINE)
        return mainSources().flatMap { (file, text, pkg) ->
            val imports = importLine.findAll(text).associate { it.groupValues[1].substringAfterLast('.') to it.groupValues[1] }
            sites.flatMap { site -> site.findAll(text).map { it.groupValues[1] }.toList() }.map { name ->
                val type = when {
                    '.' in name -> name
                    name in imports -> imports.getValue(name)
                    else -> "$pkg.$name"
                }
                type to file.fileName.toString()
            }
        }.toSet()
    }

    @Test
    fun startingTheGraphLeavesTheLiveLayoutHookToMain() {
        // Every composeApp test starts the graph: a hook added there would pile up, one per start.
        assertTrue(koin.get<com.programmersbox.scrcpyviewer.inspect.live.LiveLayout>().installShutdownHook(), "AppModule already installed it")
    }
}
