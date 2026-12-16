package fr.juliendufresne.invokenav

import com.intellij.codeInsight.TargetElementUtil
import com.intellij.codeInsight.navigation.CtrlMouseData
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.codeInsight.navigation.actions.GotoDeclarationOrUsageHandler2
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.lang.psi.elements.Method
import java.util.concurrent.TimeUnit

/**
 * Queries the registered handlers the way the platform does, including its offset handling (it shifts the offset onto
 * an adjacent identifier to find the source element).
 *
 * `<caret>` stands for the mouse pointer: on the left half of the character after it, or the right half of the one
 * before it.
 */
class InvokeGotoDeclarationHandlerTest : BasePlatformTestCase() {

    private val classes = """
        namespace App;

        class Handler { public function __invoke(int ${'$'}x): int { return ${'$'}x; } }
        class ChildHandler extends Handler {}
        class OtherHandler { public function __invoke() {} }
        class NotInvokable { public function run() {} }
    """.trimIndent()

    fun testCalleeClosingParenthesis() {
        assertInvoke(
            """
            class Service {
                private Handler ${'$'}handler;
                public function run() { (${'$'}this->handler<caret>)(1); }
            }
            """,
            "App\\Handler::__invoke",
        )
    }

    fun testArgumentListOpeningParenthesis() {
        assertInvoke(
            """
            class Service {
                private Handler ${'$'}handler;
                public function run() { (${'$'}this->handler)<caret>(1); }
            }
            """,
            "App\\Handler::__invoke",
        )
    }

    fun testCalleeClosingParenthesisOnPreviousLine() {
        assertInvoke("function run(Handler \$cb) {\n    (\$cb<caret>)\n        (1);\n}", "App\\Handler::__invoke")
    }

    fun testWhitespaceBetweenCalleeAndArguments() {
        assertInvoke("function run(Handler \$cb) {\n    (\$cb)\n    <caret>    (1);\n}", "App\\Handler::__invoke")
    }

    fun testArgumentListOpeningParenthesisOnNextLine() {
        assertInvoke("function run(Handler \$cb) {\n    (\$cb)\n        <caret>(1);\n}", "App\\Handler::__invoke")
    }

    fun testVariableCallee() {
        assertInvoke("function run(Handler \$cb) { \$cb<caret>(1); }", "App\\Handler::__invoke")
    }

    fun testMethodReturningInvokable() {
        assertInvoke(
            """
            class Factory {
                public function make(): Handler { return new Handler(); }
                public function run() { ${'$'}this->make()<caret>(1); }
            }
            """,
            "App\\Handler::__invoke",
        )
    }

    fun testClosingParenthesisOfMethodReturningInvokable() {
        assertInvoke(
            """
            class Factory {
                public function make(): Handler { return new Handler(); }
                public function run() { ${'$'}this->make(<caret>)(1); }
            }
            """,
            "App\\Handler::__invoke",
        )
    }

    fun testInheritedInvoke() {
        assertInvoke("function run(ChildHandler \$cb) { \$cb<caret>(1); }", "App\\Handler::__invoke")
    }

    fun testUnionType() {
        assertInvoke(
            "function run(Handler|OtherHandler \$cb) { \$cb<caret>(1); }",
            "App\\Handler::__invoke",
            "App\\OtherHandler::__invoke",
        )
    }

    fun testUnionWithPrimitiveType() {
        assertInvoke("function run(callable|Handler|null \$cb) { \$cb<caret>(1); }", "App\\Handler::__invoke")
    }

    fun testIgnoresCalleeOpeningParenthesis() {
        assertNotInvoke(
            """
            class Service {
                private Handler ${'$'}handler;
                public function run() { <caret>(${'$'}this->handler)(1); }
            }
            """,
        )
    }

    fun testIgnoresArgumentListClosingParenthesis() {
        assertNotInvoke(
            """
            class Service {
                private Handler ${'$'}handler;
                public function run() { (${'$'}this->handler)(1<caret>); }
            }
            """,
        )
    }

    fun testIgnoresFirstArgument() {
        assertNotInvoke("function run(Handler \$cb, Handler \$other) { \$cb(<caret>\$other); }")
    }

    fun testIgnoresParenthesesOfNewExpressionInArguments() {
        assertNotInvoke("function run(Handler \$cb) { \$cb(new NotInvokable(<caret>)); }")
        assertNotInvoke("function run(Handler \$cb) { \$cb(new NotInvokable()<caret>); }")
    }

    fun testIgnoresParenthesesInsideArguments() {
        assertNotInvoke("function run(Handler \$cb, Handler \$other) { \$cb(<caret>(\$other)); }")
    }

    fun testIgnoresPrimitiveCallee() {
        assertNotInvoke("function run(callable|string \$cb) { \$cb<caret>(1); }")
    }

    fun testIgnoresClassWithoutInvoke() {
        assertNotInvoke("function run(NotInvokable \$cb) { \$cb<caret>(); }")
    }

    fun testIgnoresPlainFunctionCall() {
        assertNotInvoke("function foo() {}\nfoo<caret>();")
    }

    fun testIgnoresNamespacedFunctionCall() {
        assertNotInvoke("function foo() {}\n\\App\\foo<caret>();")
    }

    fun testIgnoresMethodCall() {
        assertNotInvoke("function run(Handler \$h) { \$h->__invoke<caret>(1); }")
    }

    fun testUnderlinesEndOfCallee() {
        // The platform prefers a `)` or an identifier ending at the pointer, and offers no way to override it.
        assertEquals(")", underlined("function run(Handler \$cb) { (\$cb)<caret>(1); }"))
        assertEquals("\$cb", underlined("function run(Handler \$cb) { (\$cb<caret>)(1); }"))
        assertEquals("\$cb", underlined("function run(Handler \$cb) { \$cb<caret>(1); }"))
    }

    private fun assertInvoke(code: String, vararg expected: String) {
        assertEquals(expected.sorted(), invokeTargets(code))
    }

    /** Asserts that this plugin's navigation does not apply (the platform's own may still do). */
    private fun assertNotInvoke(code: String) {
        assertEquals(emptyList<String>(), invokeTargets(code))
    }

    private fun invokeTargets(code: String): List<String> {
        configure(code)
        val editor = myFixture.editor
        val offset = myFixture.caretOffset
        // Same lookup as the platform: the source element is at the shifted offset, but handlers get the raw one.
        val sourceElement = myFixture.file.findElementAt(
            TargetElementUtil.adjustOffset(myFixture.file, editor.document, offset),
        )
        val targets = GotoDeclarationHandler.EP_NAME.extensionList
            .firstNotNullOfOrNull { handler ->
                handler.getGotoDeclarationTargets(sourceElement, offset, editor)?.takeIf { it.isNotEmpty() }
            }
        return targets.orEmpty()
            .filterIsInstance<Method>()
            .filter { it.name == "__invoke" }
            .map { it.fqn.removePrefix("\\").replace(".", "::") }
            .sorted()
    }

    /** Returns the text underlined by Ctrl/Cmd+hover. */
    private fun underlined(code: String): String? {
        configure(code)
        val editor = myFixture.editor
        val file = myFixture.file
        val offset = myFixture.caretOffset

        // Computing the hover data creates navigation requests, which must not run on the EDT.
        val data = ApplicationManager.getApplication()
            .executeOnPooledThread<CtrlMouseData?> {
                runReadAction { GotoDeclarationOrUsageHandler2.getCtrlMouseData(editor, file, offset) }
            }
            .get(30, TimeUnit.SECONDS)
        return data?.ranges?.joinToString("") { file.text.substring(it.startOffset, it.endOffset) }
    }

    private fun configure(code: String) {
        myFixture.configureByText("test.php", "<?php\n$classes\n\n${code.trimIndent()}\n")
    }
}
