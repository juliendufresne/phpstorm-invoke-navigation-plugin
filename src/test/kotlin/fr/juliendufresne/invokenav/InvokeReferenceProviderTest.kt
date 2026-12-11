package fr.juliendufresne.invokenav

import com.intellij.codeInsight.navigation.CtrlMouseData
import com.intellij.codeInsight.navigation.actions.GotoDeclarationOrUsageHandler2
import com.intellij.model.psi.ImplicitReferenceProvider
import com.intellij.model.psi.PsiSymbolService
import com.intellij.model.psi.impl.targetSymbols
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jetbrains.php.lang.psi.elements.Method
import java.util.concurrent.TimeUnit

/**
 * Goes through the same entry point as Ctrl/Cmd+hover and Go to Declaration, so the platform's own offset handling
 * (it also looks at the element just before the offset) is part of what is tested.
 *
 * `<caret>` stands for the mouse pointer: on the left half of the character after it, or the right half of the one
 * before it.
 */
class InvokeReferenceProviderTest : BasePlatformTestCase() {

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

    fun testProviderIsRegistered() {
        assertTrue(ImplicitReferenceProvider.EP_NAME.extensionList.any { it is InvokeReferenceProvider })
    }

    /** Asserts that hovering underlines the `(` opening the arguments and navigates to [expected]. */
    private fun assertInvoke(code: String, vararg expected: String) {
        val hover = hover(code)
        assertEquals("underlined text", "(", hover.underlined)
        assertEquals(expected.sorted(), hover.targets)
    }

    /** Asserts that hovering does not produce this plugin's navigation (the platform's own may still apply). */
    private fun assertNotInvoke(code: String) {
        val hover = hover(code)
        assertFalse("unexpected __invoke navigation: $hover", hover.underlined == "(" && hover.targets.isNotEmpty())
    }

    private data class Hover(val underlined: String?, val targets: List<String>)

    private fun hover(code: String): Hover {
        myFixture.configureByText("test.php", "<?php\n$classes\n\n${code.trimIndent()}\n")
        val editor = myFixture.editor
        val file = myFixture.file
        val offset = myFixture.caretOffset

        // Computing the hover data creates navigation requests, which must not run on the EDT.
        val data = ApplicationManager.getApplication()
            .executeOnPooledThread<CtrlMouseData?> {
                runReadAction { GotoDeclarationOrUsageHandler2.getCtrlMouseData(editor, file, offset) }
            }
            .get(30, TimeUnit.SECONDS)
        val underlined = data?.ranges?.joinToString("") { file.text.substring(it.startOffset, it.endOffset) }

        val targets = targetSymbols(file, offset)
            .mapNotNull { PsiSymbolService.getInstance().extractElementFromSymbol(it) as? Method }
            .filter { it.name == "__invoke" }
            .map { it.fqn.removePrefix("\\").replace(".", "::") }
            .sorted()

        return Hover(underlined, targets)
    }
}
