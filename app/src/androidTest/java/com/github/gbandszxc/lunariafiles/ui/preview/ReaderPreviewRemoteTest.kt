package com.github.gbandszxc.lunariafiles.ui.preview

import android.view.KeyEvent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.github.gbandszxc.lunariafiles.data.CodeReadingSettings
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.LocalFileSource
import com.github.gbandszxc.lunariafiles.data.NovelReadingSettings
import com.github.gbandszxc.lunariafiles.data.PlainReadingSettings
import com.github.gbandszxc.lunariafiles.data.ReadingMode
import com.github.gbandszxc.lunariafiles.data.ReadingState
import com.github.gbandszxc.lunariafiles.data.TextReadingSettings
import com.github.gbandszxc.lunariafiles.domain.StreamingMedia
import com.github.gbandszxc.lunariafiles.ui.theme.TvDisplayScale
import com.github.gbandszxc.lunariafiles.ui.theme.TvTheme
import com.github.gbandszxc.lunariafiles.viewmodel.PreviewState
import com.github.gbandszxc.lunariafiles.viewmodel.ReaderController
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReaderPreviewRemoteTest {
    @get:Rule
    val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun spreadsCrossChaptersWithoutMovingTheAnchorAndPageButtonsKeepProgressCentered() {
        val controller = open(".epub") { writeBook(it) }
        fun expectSpread(first: Int, second: Int?) {
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("正文 $first", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                    (second == null || compose.onAllNodesWithText("正文 $second", substring = true).fetchSemanticsNodes().isNotEmpty())
            }
            assertEquals("$first.xhtml", controller.state.value.location.resource)
            compose.onNodeWithTag("reader-body").assertIsFocused()
            compose.onNodeWithTag("reader-controls").assertDoesNotExist()
            if (second == null) compose.onNodeWithText("正文 4", substring = true).assertDoesNotExist()
        }

        expectSpread(1, 2)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        expectSpread(3, 4)
        val left = bounds("reader-page-start")
        val right = bounds("reader-page-end")
        assertTrue(left.right < right.left)
        assertEquals(left.width, right.width, 1f)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("目录").assertIsFocused()
        expectProgress("4/5  80%")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithContentDescription("下一页").assertIsFocused()
        val progress = bounds("reader-progress")
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        compose.onNodeWithContentDescription("上一页").assertIsFocused()
        assertEquals(progress, bounds("reader-progress"))
        assertEquals(left, bounds("reader-page-start"))
        assertEquals(right, bounds("reader-page-end"))
        // 跨资源翻页时不能重建菜单，否则连续确认会误开目录。
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("正文 2", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("上一页").assertIsFocused()
        expectProgress("2/5  40%")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("正文 4", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("下一页").assertIsFocused()
        press(KeyEvent.KEYCODE_BACK)
        expectSpread(3, 4)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        expectSpread(5, null)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        expectProgress("5/5  100%")
        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        expectSpread(3, 4)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        expectSpread(1, 2)
    }

    @Test
    fun novelCountsUnequalChaptersAndRepaginatesBeforeTheSameAnchor() {
        val controller = open(".epub") { writeBook(it, "<p>海边的灯亮了。</p>".repeat(180)) }
        compose.waitUntil(5_000) { controller.state.value.section != null }
        compose.runOnIdle {
            controller.updateNovelSettings { it.copy(doublePage = false) }
            controller.jump(controller.state.value.catalog.chapters[2])
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("正文 3", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        // 第三章起至书末恰好三页。不论首章排成多少页，当前位置后都应只剩两页。
        fun checkPages(previousTotal: Int): Int {
            var total = 0
            var label = ""
            compose.waitUntil(10_000) {
                label = compose.onNodeWithTag("reader-progress").fetchSemanticsNode()
                    .config[SemanticsProperties.Text].single().text
                total = label.substringAfter('/').substringBefore(' ').toIntOrNull() ?: 0
                total > previousTotal
            }
            val percent = (total - 2) * 100.0 / total
            assertEquals("${total - 2}/$total", label.substringBefore(' '))
            assertEquals(percent, label.substringAfterLast(' ').removeSuffix("%").toDouble(), 0.0051)
            assertEquals("3.xhtml", controller.state.value.location.resource)
            return total
        }
        val initial = checkPages(5)
        compose.runOnIdle {
            controller.updateNovelSettings { it.copy(paragraphGapDp = 24) }
        }
        val spaced = checkPages(initial)
        compose.runOnIdle {
            controller.updateNovelSettings { it.copy(fontSp = 26) }
        }
        checkPages(spaced)
    }

    private fun expectProgress(label: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun codeAndPlainTextStayInOneColumnAcrossMenuAndModeChanges() {
        val controller = open(".kt") { it.writeText("val answer = 42\n".repeat(160)) }
        fun expectSingle(mode: ReadingMode) {
            compose.waitUntil(5_000) {
                controller.state.value.mode == mode &&
                    compose.onAllNodesWithTag("reader-page-start").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("reader-page-end").assertDoesNotExist()
            compose.onNodeWithTag("reader-body").assertIsFocused()
            compose.onNodeWithTag("reader-controls").assertDoesNotExist()
            assertTrue(bounds("reader-page-start").width > bounds("reader-body").width * 0.8f)
        }

        expectSingle(ReadingMode.Code)
        val code = bounds("reader-page-start")
        press(KeyEvent.KEYCODE_ENTER)
        compose.onNodeWithContentDescription("自动 / 代码").assertIsFocused()
        assertEquals(code, bounds("reader-page-start"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        expectSingle(ReadingMode.Plain)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val position = controller.state.value.location
        assertTrue(position.offset > 0)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.onNodeWithContentDescription("纯文本").assertIsFocused()
        press(KeyEvent.KEYCODE_BACK)
        expectSingle(ReadingMode.Plain)
        assertEquals(position, controller.state.value.location)
    }

    @Test
    fun modeSpecificSettingsDialogsExposeOnlyOwnSettingsAndSyncGlobally() {
        val store = MutableStateFlow(TextReadingSettings.Default)
        val controller = open(".kt", store) { it.writeText("val answer = 42\n".repeat(40)) }
        compose.waitUntil(5_000) { controller.state.value.mode == ReadingMode.Code && controller.state.value.section != null }

        fun inDialog(text: String) = compose.onNode(hasAnyAncestor(isDialog()) and hasText(text))
        fun inDialogAction(description: String) =
            compose.onNode(hasAnyAncestor(isDialog()) and androidx.compose.ui.test.hasContentDescription(description))

        press(KeyEvent.KEYCODE_ENTER)
        compose.onNodeWithContentDescription("代码设置").performClick()
        inDialog("代码设置").assertExists()
        inDialog("全局生效").assertExists()
        inDialog("自动换行").assertExists()
        inDialog("行距").assertDoesNotExist()
        inDialog("显示行号").assertDoesNotExist()
        inDialogAction("恢复默认").assertIsNotEnabled()
        inDialogAction("增大字号").performClick()
        compose.waitUntil(5_000) { store.value.code.fontSp == 18 && store.value.plain.fontSp == 17 }
        inDialogAction("恢复默认").performClick()
        compose.waitUntil(5_000) { store.value.code.fontSp == 17 }
        inDialogAction("完成").performClick()

        compose.runOnIdle {
            controller.setOptions(controller.state.value.options.copy(mode = ReadingMode.Plain))
        }
        compose.waitUntil(5_000) { controller.state.value.mode == ReadingMode.Plain }
        press(KeyEvent.KEYCODE_ENTER)
        compose.onNodeWithContentDescription("纯文本设置").performClick()
        inDialog("纯文本设置").assertExists()
        inDialog("显示行号").assertExists()
        inDialog("自动换行").assertDoesNotExist()
        inDialog("行距").assertDoesNotExist()
        inDialogAction("增大字号").performClick()
        compose.waitUntil(5_000) { store.value.plain.fontSp == 18 && store.value.code.fontSp == 17 }
        inDialogAction("完成").performClick()

        compose.runOnIdle {
            controller.setOptions(controller.state.value.options.copy(mode = ReadingMode.Novel))
        }
        compose.waitUntil(5_000) { controller.state.value.mode == ReadingMode.Novel }
        press(KeyEvent.KEYCODE_ENTER)
        compose.onNodeWithContentDescription("小说设置").performClick()
        inDialog("小说设置").assertExists()
        inDialog("行距").assertExists()
        inDialog("纸色").assertExists()
        inDialog("横屏双页").assertExists()
        inDialog("自动换行").assertDoesNotExist()
        inDialog("显示行号").assertDoesNotExist()
        inDialog("20 sp").assertExists()
        inDialogAction("增大字号").performClick()
        compose.waitUntil(5_000) { store.value.novel.fontSp == 21 }
        inDialogAction("恢复默认").performClick()
        compose.waitUntil(5_000) { store.value.novel.fontSp == 20 }
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun press(code: Int) {
        instrumentation.sendKeyDownUpSync(code)
        compose.waitForIdle()
    }

    private fun open(
        extension: String,
        store: MutableStateFlow<TextReadingSettings> = MutableStateFlow(TextReadingSettings.Default),
        write: (File) -> Unit,
    ): ReaderController {
        val directory = instrumentation.targetContext.cacheDir
        val file = File.createTempFile("reader", extension, directory).also(write)
        val source = LocalFileSource(directory)
        val item = FileItem(file.name, FileHandle(source.key, source.kind, file.name), FileKind.Text, file.length(), null)
        val controller = ReaderController(
            media = StreamingMedia(source, item),
            restore = { ReadingState() },
            save = {},
            observeSettings = { store },
            readSettings = { store.value },
            saveNovel = { novel -> store.value = store.value.copy(novel = novel) },
            saveCode = { code -> store.value = store.value.copy(code = code) },
            savePlain = { plain -> store.value = store.value.copy(plain = plain) },
            resetNovel = { store.value = store.value.copy(novel = NovelReadingSettings.Default) },
            resetCode = { store.value = store.value.copy(code = CodeReadingSettings.Default) },
            resetPlain = { store.value = store.value.copy(plain = PlainReadingSettings.Default) },
        )
        compose.setContent {
            LaunchedEffect(controller) {
                try {
                    controller.run {}
                } finally {
                    file.delete()
                }
            }
            TvTheme {
                TvDisplayScale(1f) { TextPreview(file.name, PreviewState(reader = controller), {}) }
            }
        }
        return controller
    }

    private fun writeBook(file: File, extraFirstChapter: String = "") = ZipOutputStream(file.outputStream()).use { zip ->
        fun entry(path: String, text: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
        val chapters = 1..5
        entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>""")
        val items = chapters.joinToString("") { """<item id="c$it" href="$it.xhtml" media-type="application/xhtml+xml"/>""" }
        val order = chapters.joinToString("") { """<itemref idref="c$it"/>""" }
        entry("book.opf", """<package><metadata><title>远航</title></metadata><manifest>$items</manifest><spine>$order</spine></package>""")
        for (index in chapters) {
            val extra = if (index == 1) extraFirstChapter else ""
            entry("$index.xhtml", """<html><body><h1>第 $index 章</h1><p>正文 $index</p>$extra</body></html>""")
        }
    }
}
