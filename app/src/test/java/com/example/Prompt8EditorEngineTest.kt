package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.OasisDatabase
import com.example.data.projects.CreateProjectRequest
import com.example.data.projects.ProjectFileService
import com.example.data.projects.ProjectService
import com.example.data.providers.ProviderService
import com.example.data.providers.adapters.ProviderAdapterRegistry
import com.example.data.security.InMemoryCredentialVault
import com.example.data.storage.RoomProjectRepository
import com.example.data.storage.RoomProviderRepository
import com.example.domain.model.ProjectFramework
import com.example.domain.model.ProjectOperationResult
import com.example.domain.model.ProjectType
import com.example.ui.components.projects.CodeEditorTransform
import com.example.ui.components.projects.CodeFoldingEngine
import com.example.ui.components.projects.CodeSearchEngine
import com.example.ui.components.projects.EditorUndoHistory
import com.example.ui.components.projects.OasisSyntaxHighlighter
import com.example.ui.state.AutosavePhase
import com.example.ui.state.ProjectWorkspaceViewModel
import com.example.ui.theme.BlackThemeTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Prompt8EditorEngineTest {

  private var openDb: OasisDatabase? = null

  @After
  fun tearDown() {
    openDb?.close()
    openDb = null
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.filesDir.resolve("oasis_projects").deleteRecursively()
  }

  @Test
  fun `syntax highlighter covers all required languages and search matches safely`() {
    val samples =
      mapOf(
        "html" to "<!doctype html><!-- comment --><html><body><h1>Title</h1></body></html>",
        "css" to "body { color: #fff; padding: 16px; }",
        "js" to "const fn = () => 'hello'; // note\nreturn 42;",
        "ts" to "interface User { readonly id: number; name: string; }",
        "json" to """{"name": "oasis", "version": 8, "active": true}""",
        "py" to "# python script\ndef greet(name):\n  return 'hi'\n",
        "java" to "public class App { private int count = 1; // ok\n}",
        "c" to "int main() { return 0; /* done */ }",
        "cpp" to "namespace oasis { struct Node { int value = 7; }; }",
        "cs" to "[Serializable]\npublic class Worker { public void Run() { var ok = true; } }",
        "md" to "# Heading One\n## Subheading\nBody line",
        "xml" to "<!-- manifest --><manifest package=\"com.oasis\"/>",
        "yaml" to "name: oasis-build\nenabled: true\n# yaml comment",
      )

    samples.forEach { (ext, code) ->
      assertTrue("Expected support for .$ext", OasisSyntaxHighlighter.supportsHighlighting(ext))
      val highlighted = OasisSyntaxHighlighter.highlight(code, ext, BlackThemeTokens)
      assertEquals(code, highlighted.text)
      assertTrue("Expected spans for .$ext", highlighted.spanStyles.isNotEmpty())
    }

    // Large file > 450 lines + active search highlights never crashes or loses characters
    val hugeCode = (1..600).joinToString("\n") { "val item$it = $it // line $it" }
    val matches = CodeSearchEngine.findMatches(hugeCode, "item450", matchCase = true)
    assertEquals(1, matches.size)
    val highlightedHuge =
      OasisSyntaxHighlighter.highlight(
        source = hugeCode,
        extension = "kt",
        colors = BlackThemeTokens,
        searchMatches = matches,
        activeMatchIndex = 0,
      )
    assertEquals(hugeCode.length, highlightedHuge.text.length)
    assertTrue(highlightedHuge.spanStyles.isNotEmpty())
  }

  @Test
  fun `smart enter auto indent, block split, bracket pairing, skip over, and pair backspace work reliably`() {
    // Auto-pair opening brace
    val beforeBrace = TextFieldValue("fun test() ", TextRange(11))
    val typedBrace = TextFieldValue("fun test() {", TextRange(12))
    val afterBrace = CodeEditorTransform.applySmartEdit(beforeBrace, typedBrace)
    assertEquals("fun test() {}", afterBrace.text)
    assertEquals(TextRange(12), afterBrace.selection)

    // Smart Enter inside empty {} splits across lines with indent + cursor in middle
    val pressEnterInside = TextFieldValue("fun test() {\n}", TextRange(13))
    val afterEnter = CodeEditorTransform.applySmartEdit(afterBrace, pressEnterInside)
    assertEquals("fun test() {\n  \n}", afterEnter.text)
    assertEquals(TextRange(15), afterEnter.selection)

    // Closer skip-over when typing '}' before '}'
    val beforeSkip = TextFieldValue("val list = (1)", TextRange(13))
    val typedCloser = TextFieldValue("val list = (1))", TextRange(14))
    val afterSkip = CodeEditorTransform.applySmartEdit(beforeSkip, typedCloser)
    assertEquals("val list = (1)", afterSkip.text)
    assertEquals(TextRange(14), afterSkip.selection)

    // Symmetric pair backspace on empty '()' deletes both
    val beforeDel = TextFieldValue("call()", TextRange(5))
    val deletedOpen = TextFieldValue("call)", TextRange(4))
    val afterDel = CodeEditorTransform.applySmartEdit(beforeDel, deletedOpen)
    assertEquals("call", afterDel.text)
    assertEquals(TextRange(4), afterDel.selection)

    // Multi-line Tab indent & Shift+Tab outdent
    val multi = TextFieldValue("line1\nline2", TextRange(0, 11))
    val indented = CodeEditorTransform.indentSelection(multi)
    assertEquals("  line1\n  line2", indented.text)
    val outdented = CodeEditorTransform.outdentSelection(indented)
    assertEquals("line1\nline2", outdented.text)
  }

  @Test
  fun `undo redo history restores text and cursor selections across coalesced and discrete edits`() {
    var history = EditorUndoHistory()
    val v0 = TextFieldValue("a", TextRange(1))
    val v1 = TextFieldValue("ab", TextRange(2))
    val v2 = TextFieldValue("abc", TextRange(3))
    val v3 = TextFieldValue("abc ", TextRange(4)) // space is boundary

    history = history.recordEdit(v0, v1, nowMs = 1_000L)
    history = history.recordEdit(v1, v2, nowMs = 1_100L) // coalesced into v0 step
    history = history.recordEdit(v2, v3, nowMs = 1_200L) // boundary -> new step

    val (undoToV2, afterUndo1) = history.undo(v3)!!
    assertEquals(v2, undoToV2)

    val (undoToV0, afterUndo2) = afterUndo1.undo(undoToV2)!!
    assertEquals(v0, undoToV0)
    assertFalse(afterUndo2.canUndo)

    val (redoToV2, afterRedo1) = afterUndo2.redo(undoToV0)!!
    assertEquals(v2, redoToV2)
    val (redoToV3, _) = afterRedo1.redo(redoToV2)!!
    assertEquals(v3, redoToV3)
  }

  @Test
  fun `find and replace plus safe code folding preserve all hidden lines cleanly`() {
    val source =
      """
      fun alpha() {
        val x = 1
        val y = 2
        val sum = x + y
      }

      fun beta() {
        val name = "oasis"
        return name
      }
      """.trimIndent()

    // Find & Replace All
    val matches = CodeSearchEngine.findMatches(source, "val", matchCase = true)
    assertEquals(4, matches.size)
    val (replacedAll, count) = CodeSearchEngine.replaceAll(source, "val", "var", matchCase = true)
    assertEquals(4, count)
    assertEquals(0, CodeSearchEngine.findMatches(replacedAll, "val", matchCase = true).size)

    // Folding blocks detection & merge without losing folded content
    val blocks = CodeFoldingEngine.detectFoldableBlocks(source, "kt")
    assertEquals(2, blocks.size)
    val projection =
      CodeFoldingEngine.projectDocument(
        fullText = source,
        blocks = blocks,
        collapsedStartLines = setOf(blocks.first().startLine),
      )
    assertTrue(projection.isFolded)
    assertFalse(projection.displayText.contains("val sum = x + y"))

    // Edit beta() in display text while alpha() is folded -> folded alpha lines stay intact!
    val editedDisplay = projection.displayText.replace("return name", "return \"done\"")
    val mergedFull =
      CodeFoldingEngine.mergeDisplayEditIntoFullBuffer(
        originalFullText = source,
        previousProjection = projection,
        editedDisplayText = editedDisplay,
      )
    assertTrue(mergedFull.contains("val sum = x + y"))
    assertTrue(mergedFull.contains("return \"done\""))

    // Python indent folding check
    val pyCode =
      """
      def build_app():
        step1 = True
        step2 = True
        return step1
      """.trimIndent()
    val pyBlocks = CodeFoldingEngine.detectFoldableBlocks(pyCode, "py")
    assertEquals(1, pyBlocks.size)
  }

  @Test
  fun `viewmodel supports multi tab isolation, debounced autosave, external conflict protection, and file moves`() =
    runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val db =
        Room.inMemoryDatabaseBuilder(context, OasisDatabase::class.java)
          .allowMainThreadQueries()
          .build()
      openDb = db

      val projectRepo = RoomProjectRepository(db.projectDao())
      val fileService = ProjectFileService(context, db.projectDao())
      val projectService = ProjectService(projectRepo, fileService)
      val vault = InMemoryCredentialVault()
      val providerRepo = RoomProviderRepository(db.providerDao(), vault)
      val providerService = ProviderService(providerRepo, vault, ProviderAdapterRegistry())

      val created =
        (projectService.createProject(
          CreateProjectRequest(
            name = "Editor Suite",
            type = ProjectType.WEB_APP,
            framework = ProjectFramework.VANILLA_WEB,
          )
        ) as ProjectOperationResult.Success)
          .data

      val vm = ProjectWorkspaceViewModel(projectService, providerService, autosaveDelayMs = 80L)
      val collectJob = launch { vm.uiState.collect() }

      suspend fun waitUntilCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!predicate() && System.currentTimeMillis() - start < timeoutMs) {
          Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
          delay(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
      }

      vm.bindProject(created.id)
      waitUntilCondition { vm.uiState.value.files.isNotEmpty() }

      // Open index.html and src/styles.css into independent tabs
      vm.openFileByPath("index.html")
      waitUntilCondition { vm.uiState.value.openTabs.any { it.path == "index.html" } }
      vm.openFileByPath("src/styles.css")
      waitUntilCondition { vm.uiState.value.openTabs.any { it.path == "src/styles.css" } }
      assertEquals(2, vm.uiState.value.openTabs.size)
      assertEquals("src/styles.css", vm.uiState.value.activeTabPath)

      // Edit styles.css -> debounced autosave triggers automatically within ~300ms
      vm.replaceActiveTabText("body { margin: 0; }\n", TextRange(0))
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      assertTrue(vm.uiState.value.hasUnsavedChanges)
      waitUntilCondition { vm.uiState.value.activeEditorTab?.autosaveStatus?.phase == AutosavePhase.SAVED }
      val tabAfterAutosave = vm.uiState.value.activeEditorTab!!
      assertFalse(tabAfterAutosave.isDirty)
      assertEquals(AutosavePhase.SAVED, tabAfterAutosave.autosaveStatus.phase)
      assertEquals("Autosaved", tabAfterAutosave.autosaveStatus.message)

      // Verify disk actually contains autosaved content
      val onDisk = fileService.projectDirectory(created.id).resolve("src/styles.css").readText()
      assertTrue(onDisk.contains("margin: 0"))

      // Switch to index.html and simulate external modification while index.html has dirty edits
      vm.selectEditorTab("index.html")
      Shadows.shadowOf(Looper.getMainLooper()).idle()
      val externalRes =
        fileService.writeFile(
          created.id,
          "index.html",
          "<html><body>External v2</body></html>",
        )
      assertTrue(externalRes is ProjectOperationResult.Success)
      waitUntilCondition { vm.uiState.value.files.any { it.path == "index.html" && it.content?.contains("External v2") == true } }

      // Dirty edit in index.html must detect external conflict rather than silently overwriting!
      vm.replaceActiveTabText("<html><body>Manual Draft Protected</body></html>", TextRange(0))
      var saveAttempt: ProjectOperationResult<*>? = null
      vm.saveSelectedFile(forceOverwrite = false) { saveAttempt = it }
      waitUntilCondition { saveAttempt != null }
      assertTrue(saveAttempt is ProjectOperationResult.Error)
      assertNotNull(vm.uiState.value.activeEditorTab?.externalConflictMessage)
      // Buffer must NOT be lost on error/conflict
      assertTrue(vm.uiState.value.editorContent.contains("Manual Draft Protected"))

      // Force overwrite resolves conflict cleanly
      saveAttempt = null
      vm.saveSelectedFile(forceOverwrite = true) { saveAttempt = it }
      waitUntilCondition { saveAttempt != null }
      assertTrue(saveAttempt is ProjectOperationResult.Success)
      assertNull(vm.uiState.value.activeEditorTab?.externalConflictMessage)
      assertFalse(vm.uiState.value.hasUnsavedChanges)

      // Move src/styles.css -> styles/main.css updates disk + active tab + recent list
      var moveRes: ProjectOperationResult<*>? = null
      vm.moveFileOrFolder("src/styles.css", "styles/main.css") { moveRes = it }
      waitUntilCondition { moveRes != null }
      assertTrue(moveRes is ProjectOperationResult.Success)
      assertTrue(fileService.projectDirectory(created.id).resolve("styles/main.css").exists())
      assertFalse(fileService.projectDirectory(created.id).resolve("src/styles.css").exists())
      assertTrue(vm.uiState.value.openTabs.any { it.path == "styles/main.css" })

      collectJob.cancel()
    }
}
