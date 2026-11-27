package ac.mdiq.podcini.benchmark

import android.content.Intent
import androidx.benchmark.macro.*
import androidx.benchmark.macro.junit4.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.*
import org.junit.runner.RunWith

private const val TARGET = "studio.camille.podcini.benchmark"
private val args get() = InstrumentationRegistry.getArguments()
private fun seed() {
    val context = InstrumentationRegistry.getInstrumentation().context
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    val count = args.getString("fixtureSize")?.toInt() ?: 100000
    context.startActivity(Intent().setClassName(TARGET, "ac.mdiq.podcini.benchmark.FixtureActivity")
        .putExtra("episodes", count).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    check(device.wait(Until.hasObject(By.text("Fixture ready: $count")), 240000)) { "Fixture did not finish" }
    device.executeShellCommand("dumpsys deviceidle whitelist +$TARGET")
    device.executeShellCommand("pm grant $TARGET android.permission.POST_NOTIFICATIONS")
    device.pressHome()
}
private fun MacrobenchmarkScope.click(text: String) {
    val item = device.wait(Until.findObject(By.text(text)), 20000) ?: error("Missing UI: $text")
    item.click(); device.waitForIdle()
}
private fun MacrobenchmarkScope.freshActivity() {
    device.executeShellCommand("am force-stop $TARGET")
    startActivityAndWait(Intent().setClassName(TARGET, "ac.mdiq.podcini.activity.MainActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
}
private fun MacrobenchmarkScope.podcastList() {
    click("Library")
    if (device.hasObject(By.desc("Search episodes"))) { device.pressBack(); device.waitForIdle() }
    device.findObject(By.text("Podcasts"))?.click()
    check(device.wait(Until.hasObject(By.text("Podcast 0").hasAncestor(By.scrollable(true))), 20000)) { "Podcast list did not load" }
}
private fun MacrobenchmarkScope.openPodcast() {
    checkNotNull(device.wait(Until.findObject(By.text("Podcast 0").hasAncestor(By.scrollable(true))), 20000)).click()
    check(device.wait(Until.hasObject(By.descStartsWith("Play Episode").hasAncestor(By.scrollable(true))), 20000))
}
private fun MacrobenchmarkScope.podcast() { podcastList(); openPodcast() }
private fun MacrobenchmarkScope.scroll() {
    val list = device.wait(Until.findObject(By.scrollable(true)), 10000) ?: error("No episode list")
    list.setGestureMargin(device.displayWidth / 5)
    repeat(5) { list.fling(Direction.DOWN); device.waitForIdle() }
}

private fun MacrobenchmarkScope.playLocal() {
    val play = device.wait(Until.findObject(By.descStartsWith("Play Episode")), 10000)
    checkNotNull(play) {
        val hierarchy = java.io.ByteArrayOutputStream()
        device.dumpWindowHierarchy(hierarchy)
        "Missing local play action: $hierarchy"
    }.click()
    check(device.wait(Until.hasObject(By.descStartsWith("Pause Episode")), 15000)) { "Local playback did not start" }
}

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class LibraryBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()
    @Before fun fixture() = seed()
    private fun measure(startup: StartupMode? = null, setup: MacrobenchmarkScope.() -> Unit = {}, block: MacrobenchmarkScope.() -> Unit) {
        benchmark.measureRepeated(packageName = TARGET,
            metrics = listOf(StartupTimingMetric(), FrameTimingMetric(), MemoryUsageMetric(MemoryUsageMetric.Mode.Max),
                TraceSectionMetric("Podcini.podcast.firstPage", TraceSectionMetric.Mode.First, label = "podcastFirstPage"),
                TraceSectionMetric("Podcini.search.firstPage", TraceSectionMetric.Mode.First, label = "searchFirstPage"),
                TraceSectionMetric("Podcini.rows.map", TraceSectionMetric.Mode.Sum, label = "rowMapping"),
                TraceSectionMetric("Podcini.orderIndex", TraceSectionMetric.Mode.Sum, label = "orderedIndex")),
            compilationMode = if (args.getString("withProfile") == "true") CompilationMode.Partial() else CompilationMode.None(),
            startupMode = startup, iterations = args.getString("iterations")?.toInt() ?: 5,
            setupBlock = setup, measureBlock = block)
    }
    @Test fun coldStartup() = measure(StartupMode.COLD, setup = { pressHome(); device.executeShellCommand("am force-stop $TARGET") }) { startActivityAndWait(); click("Library") }
    @Test fun warmStartup() = measure(StartupMode.WARM, setup = { pressHome(); startActivityAndWait(); pressHome() }) { startActivityAndWait(); click("Library") }
    @Test fun podcastFirstPage() = measure(setup = { freshActivity(); podcastList() }) { openPodcast() }
    @Test fun scrolling() = measure(setup = { freshActivity(); podcast() }) { scroll() }
    @Test fun searchFirstPage() = measure(setup = { freshActivity(); click("Search") }) {
        val input = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10000) ?: error("No search input")
        input.text = "histoire"
        check(device.wait(Until.hasObject(By.textStartsWith("Episode ")), 20000))
    }
    @Test fun playbackStart() = measure(setup = { freshActivity(); podcast() }) { playLocal() }
    @Test fun scrollingDuringPlayback() = measure(setup = { freshActivity(); podcast(); playLocal() }) {
        scroll()
        check(device.hasObject(By.desc("Pause")) || device.hasObject(By.descStartsWith("Pause Episode"))) {
            "Playback stopped before the scrolling measurement finished"
        }
    }
}

@RunWith(AndroidJUnit4::class)
class LibraryProfile {
    @get:Rule val profile = BaselineProfileRule()
    @Before fun fixture() = seed()
    @Test fun libraryJourneys() = profile.collect(packageName = TARGET, includeInStartupProfile = true) {
        pressHome(); startActivityAndWait(); podcast(); playLocal(); scroll(); click("Search")
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10000)?.text = "histoire"
        device.waitForIdle()
    }
}
