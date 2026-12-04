package me.zerot2.talaria.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InlineMathTest {
    @Test
    fun aFormulaIsSaidInPlainCharactersWhereTheyExist() {
        assertEquals("x²", mathAsText("x^2"))
        assertEquals("E = mc²", mathAsText("E = mc^2"))
        assertEquals("a₁ + a₂", mathAsText("a_1 + a_2"))
        assertEquals("x₁₀ⁿ⁺¹", mathAsText("x_{10}^{n+1}"))
        assertEquals("α ≤ β", mathAsText("\\alpha \\le \\beta"))
        assertEquals("√2", mathAsText("\\sqrt{2}"))
        assertEquals("√(x+1)", mathAsText("\\sqrt{x+1}"))
        assertEquals("a/b", mathAsText("\\frac{a}{b}"))
        assertEquals("(a+b)/(2c)", mathAsText("\\frac{a+b}{2c}"))
        assertEquals("∑ᵢ₌₁ⁿ i", mathAsText("\\sum_{i=1}^{n} i"))
        assertEquals("x ∈ ℝ", mathAsText("x \\in \\mathbb{R}"))
        assertEquals("f′(x) → ∞", mathAsText("f'(x) \\to \\infty"))
        assertEquals("sin θ", mathAsText("\\sin\\theta"))
        assertEquals("90°", mathAsText("90^\\circ"))
        assertEquals("a × b · c", mathAsText("a \\times b \\cdot c"))
        assertEquals("10 km", mathAsText("10\\,\\text{km}"))
        assertEquals("x − y", mathAsText("x - y"))
        assertEquals("(a, b)", mathAsText("\\left(a, b\\right)"))
        assertEquals("50%", mathAsText("50\\%"))
        assertEquals("x", mathAsText(" x "))
    }

    @Test
    fun whatCannotBeSaidStaysUnsaid() {
        // No character for a raised q, a lowered b or w; a command not known; a matrix; braces that do not match.
        for (source in listOf("x^q", "a_b", "x_{max}w_w", "\\begin{matrix}a\\end{matrix}", "\\mathcal{L}", "\\sqrt[3]{x}", "x^{2", "x}", "a \\\\ b", "\\frac{a}", "\\unknown", "", "x^")) {
            assertNull(source, mathAsText(source))
        }
    }

    @Test
    fun formulasInALineBecomeTextAndTheRestIsLeftAlone() {
        assertEquals("The area is πr² and the edge 2πr.", inlineMathAsText("The area is \$\\pi r^2\$ and the edge \$2\\pi r\$."))
        assertEquals("For x ≥ 0 we have √x ∈ ℝ.", inlineMathAsText("For \\(x \\ge 0\\) we have \\(\\sqrt{x} \\in \\mathbb{R}\\)."))
        assertEquals("Let x be the price.", inlineMathAsText("Let \$x\$ be the price."))
        // One that cannot be said keeps its source, exact as it was.
        assertEquals("So \$\\mathcal{L}(x)\$ it is.", inlineMathAsText("So \$\\mathcal{L}(x)\$ it is."))
        // A star in a formula is not the start of emphasis.
        assertEquals("Then a\\*b it is.", inlineMathAsText("Then \$a*b\$ it is."))
    }

    @Test
    fun aDollarThatIsMoneyIsNotAFormula() {
        for (prose in listOf(
            "It costs \$5 and then \$10 more.",
            "Between \$5 and \$10.",
            "Pay \$5\$ now.",
            "Set \$HOME and \$PATH first.",
            "A US\$20 note and a US\$50 note.",
            "\$ npm install \$",
            "Cost: \$1,200.50 (was \$1,500).",
        )) assertEquals(prose, inlineMathAsText(prose))
    }

    @Test
    fun codeIsNeverTouched() {
        val fenced = "Before \$x^2\$\n```sh\necho \$x^2\$ \\(a\\)\n```\nAfter \$y_1\$"
        assertEquals("Before x²\n```sh\necho \$x^2\$ \\(a\\)\n```\nAfter y₁", inlineMathAsText(fenced))
        assertEquals("Run `echo \$x^2\$` to see x².", inlineMathAsText("Run `echo \$x^2\$` to see \$x^2\$."))
        assertEquals("~~~\n\$a_1\$\n~~~", inlineMathAsText("~~~\n\$a_1\$\n~~~"))
        // Nothing to do: the same text comes back.
        assertEquals("No formulas here.", inlineMathAsText("No formulas here."))
    }
}
