package fr.juliendufresne.invokenav

import com.intellij.model.Symbol
import com.intellij.model.psi.ImplicitReferenceProvider
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.model.psi.PsiSymbolService
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.jetbrains.php.PhpIndex
import com.jetbrains.php.lang.lexer.PhpTokenTypes
import com.jetbrains.php.lang.psi.elements.FunctionReference
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.MethodReference
import com.jetbrains.php.lang.psi.elements.PhpExpression
import com.jetbrains.php.lang.psi.elements.PhpTypedElement
import com.jetbrains.php.lang.psi.resolve.types.PhpType

/**
 * Makes the junction between an "invokable object" callee and its argument list navigate to the `__invoke()` method
 * of the callee's class, and underlines the `(` that opens the arguments.
 *
 * Handles calls whose callee is an expression rather than a function name, for example:
 * - `($this->handler)($args)`: the `)` closing the callee and the `(` opening the arguments
 * - `$this->getHandler()($args)`: same, the `)` being the one of `getHandler()`
 * - `$callback($args)`: the `(` opening the arguments
 *
 * Any whitespace between the callee and its arguments (a call split over two lines) counts too. The other parentheses
 * and the identifiers keep their usual behavior.
 */
class InvokeReferenceProvider : ImplicitReferenceProvider {

    override fun getImplicitReference(element: PsiElement, offsetInElement: Int): PsiSymbolReference? {
        // The platform also asks about the element just before the offset. Right after the `(`, the first argument
        // keeps its own navigation (the caret sits before it, or the pointer is on its left half).
        if (element.node?.elementType == PhpTokenTypes.chLPAREN && offsetInElement > 0) return null
        val call = findInvokableCall(element) ?: return null
        val callee = call.firstChild as? PhpTypedElement ?: return null
        val openParen = argumentListOpenParen(call) ?: return null
        // Resolving types needs the indexes, which are unavailable (and would throw) while indexing.
        if (DumbService.isDumb(call.project)) return null

        val targets = findInvokeMethods(callee)
        if (targets.isEmpty()) return null

        val parenRange = openParen.textRange.shiftLeft(call.textRange.startOffset)
        return InvokeReference(call, parenRange, targets)
    }

    /**
     * Returns the invokable call [element] belongs to, if [element] is the `(` opening its arguments, the `)` ending its
     * callee, or whitespace between the two.
     */
    private fun findInvokableCall(element: PsiElement): FunctionReference? {
        val call = when {
            element.node?.elementType == PhpTokenTypes.chLPAREN -> element.parent as? FunctionReference
            element is PsiWhiteSpace -> element.parent as? FunctionReference
            element.node?.elementType == PhpTokenTypes.chRPAREN -> callEndingCalleeWith(element)
            else -> null
        } ?: return null

        // Method calls are regular named calls; a plain function call starts with an identifier or namespace.
        if (call is MethodReference) return null
        if (call.firstChild !is PhpExpression) return null
        // Whitespace counts only between the callee and the `(`, not inside the argument list.
        if (element is PsiWhiteSpace) {
            val openParen = argumentListOpenParen(call) ?: return null
            if (element.textRange.startOffset >= openParen.textRange.startOffset) return null
        }

        return call
    }

    /**
     * Returns the call whose callee ends with [token], such as the `)` in `($handler)(...)` or in
     * `$this->getHandler()(...)`.
     */
    private fun callEndingCalleeWith(token: PsiElement): FunctionReference? {
        var node = token
        while (true) {
            val parent = node.parent ?: return null
            if (parent is FunctionReference && parent.firstChild == node) return parent
            if (parent.lastChild != node) return null
            node = parent
        }
    }

    /** The only `(` directly under a call is the one opening its argument list. */
    private fun argumentListOpenParen(call: FunctionReference): PsiElement? =
        generateSequence(call.firstChild) { it.nextSibling }
            .firstOrNull { it.node?.elementType == PhpTokenTypes.chLPAREN }

    private fun findInvokeMethods(callee: PhpTypedElement): List<Method> {
        val project = callee.project

        // Only pay for global (index-based) resolution when the local type still holds unresolved signatures.
        val localType = callee.type
        val type = if (localType.isComplete) localType else localType.global(project)

        // Scalars, arrays and other primitives can never have an `__invoke()`, so skip their index lookups.
        val classFqns = type.filterPrimitives().types.filterNot { PhpType.isPluralType(it) }
        if (classFqns.isEmpty()) return emptyList()

        val phpIndex = PhpIndex.getInstance(project)
        return classFqns
            .asSequence()
            .flatMap { phpIndex.getAnyByFQN(it) }
            .mapNotNull { it.findMethodByName(INVOKE) }
            .distinct()
            .toList()
    }

    private class InvokeReference(
        private val call: FunctionReference,
        private val range: TextRange,
        private val targets: List<Method>,
    ) : PsiSymbolReference {
        override fun getElement(): PsiElement = call
        override fun getRangeInElement(): TextRange = range
        override fun resolveReference(): Collection<Symbol> =
            targets.map { PsiSymbolService.getInstance().asSymbol(it) }
    }

    private companion object {
        const val INVOKE = "__invoke"
    }
}
