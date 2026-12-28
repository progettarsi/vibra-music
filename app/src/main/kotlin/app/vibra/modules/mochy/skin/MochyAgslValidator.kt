/*
 * Vibra (2026) — Static AGSL shader sandbox validator (comment stripping, loop bounds, typed uniform table).
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import kotlin.math.abs
import kotlin.math.ceil

/**
 * Pure JVM-testable static validator for Mochy `.agsl` RuntimeShaders.
 *
 * Security invariants enforced before any shader reaches Android's `RuntimeShader(source)`:
 * - Enforces byte cap (`MochySkinLimits.MAX_SHADER_BYTES`, 32 KB).
 * - Strips `//` and `/* ... */` comments prior to inspection so comments cannot bypass checks
 *   (e.g. `uniform /*x*/ shader` or `while /**/ (`).
 * - Rejects `uniform shader`, `uniform blender`, and `uniform colorFilter` (zero arbitrary input
 *   framebuffer/texture sampling).
 * - Rejects `while`, `do`, and `goto` loops.
 * - Requires every `for (...)` loop to prove a static finite numeric trip count `<= 64` and a
 *   nested loop trip product `<= 256` to defend GPU / SurfaceFlinger against shader watchdog DoS.
 * - Parses declared scalar/vector uniforms with exact SkSL/AGSL type & arity (`float`/`half`/
 *   `float2..4`/`half2..4`/`vec2..4`/`int`/`ivec2..4`) so runtime binding never triggers
 *   `IllegalArgumentException`.
 */
object MochyAgslValidator {
    enum class UniformKind {
        FLOAT,
        INT,
    }

    data class UniformSpec(
        val name: String,
        val kind: UniformKind,
        val arity: Int,
    )

    sealed interface ValidationResult {
        data class Valid(
            val sanitizedSource: String,
            val uniforms: Map<String, UniformSpec>,
            val usesTime: Boolean,
            val usesAudio: Boolean,
            val usesProgress: Boolean,
            val usesPosition: Boolean = false,
            val usesLyrics: Boolean = false,
        ) : ValidationResult

        data class Rejected(
            val reason: String,
        ) : ValidationResult
    }

    private val FORBIDDEN_UNIFORM_REGEX = Regex("""\buniform\s+(?:shader|blender|colorFilter)\b""")
    private val FORBIDDEN_CONTROL_FLOW_REGEX = Regex("""\b(?:while|do|goto)\b""")
    private val FORBIDDEN_PARAM_QUALIFIER_REGEX = Regex("""\b(?:out|inout)\b""")
    private val MAIN_ENTRY_REGEX = Regex("""\b(?:half4|vec4|float4)\s+main\s*\(""")
    private val MAIN_DEF_REGEX =
        Regex("""\b(half4|vec4|float4)\s+main\s*\(\s*(float2|vec2|half2)\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*\)\s*\{""")
    private val UNIFORM_DECL_REGEX =
        Regex("""\buniform\s+(float[234]?|half[234]?|vec[234]|int|ivec[234])\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*;""")
    private val FOR_KEYWORD_REGEX = Regex("""\bfor\s*\(""")

    // Static numeric for-loop header: `int|float|half var = lit; var (<|<=|>|>=) lit; update`
    private val FOR_INIT_REGEX =
        Regex("""^(int|float|half)\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*=\s*([+-]?(?:\d+(?:\.\d+)?|\.\d+))$""")
    private val FOR_COND_REGEX =
        Regex("""^([a-zA-Z_][a-zA-Z0-9_]*)\s*(<=|<|>=|>)\s*([+-]?(?:\d+(?:\.\d+)?|\.\d+))$""")
    private val FOR_INC_POST_REGEX = Regex("""^([a-zA-Z_][a-zA-Z0-9_]*)\s*(\+\+|--)$""")
    private val FOR_INC_PRE_REGEX = Regex("""^(\+\+|--)\s*([a-zA-Z_][a-zA-Z0-9_]*)$""")
    private val FOR_INC_ADD_REGEX =
        Regex("""^([a-zA-Z_][a-zA-Z0-9_]*)\s*(\+=|-=)\s*([+-]?(?:\d+(?:\.\d+)?|\.\d+))$""")

    private val AUDIO_UNIFORM_NAMES = setOf("level", "bass", "mid", "treble")
    private val POSITION_UNIFORM_NAMES = setOf("position", "duration")
    private val LYRICS_UNIFORM_NAMES = setOf("line", "lineCount", "lineProgress", "wordProgress", "singing")

    fun validate(rawSource: String): ValidationResult {
        if (rawSource.isBlank()) return ValidationResult.Rejected("Empty shader source")
        if (rawSource.toByteArray(Charsets.UTF_8).size > MochySkinLimits.MAX_SHADER_BYTES) {
            return ValidationResult.Rejected("Shader exceeds ${MochySkinLimits.MAX_SHADER_BYTES} bytes")
        }
        if ('\u0000' in rawSource) {
            return ValidationResult.Rejected("Shader contains NUL byte")
        }

        val stripped = stripComments(rawSource)
        if (!MAIN_ENTRY_REGEX.containsMatchIn(stripped)) {
            return ValidationResult.Rejected("Missing AGSL main(...) entry point")
        }
        if (FORBIDDEN_UNIFORM_REGEX.containsMatchIn(stripped)) {
            return ValidationResult.Rejected("Forbidden uniform shader/blender/colorFilter")
        }
        if (FORBIDDEN_CONTROL_FLOW_REGEX.containsMatchIn(stripped)) {
            return ValidationResult.Rejected("Forbidden while/do/goto control flow")
        }
        if (FORBIDDEN_PARAM_QUALIFIER_REGEX.containsMatchIn(stripped)) {
            return ValidationResult.Rejected("Forbidden out/inout parameter qualifier")
        }

        val loopError = validateForLoops(stripped)
        if (loopError != null) {
            return ValidationResult.Rejected(loopError)
        }
        val callGraphError = validateFunctionCallGraphLoopProduct(stripped)
        if (callGraphError != null) {
            return ValidationResult.Rejected(callGraphError)
        }

        // Reject any `uniform` statement whose type is not in our scalar/vector allowlist.
        val allUniformStatements = Regex("""\buniform\s+([^;]+);""").findAll(stripped)
        val parsedUniforms = linkedMapOf<String, UniformSpec>()
        for (match in allUniformStatements) {
            val decl = "uniform ${match.groupValues[1].trim()};"
            val typed = UNIFORM_DECL_REGEX.matchEntire(decl)
                ?: return ValidationResult.Rejected("Unsupported uniform declaration: $decl")
            val typeStr = typed.groupValues[1]
            val name = typed.groupValues[2]
            val (kind, arity) = parseUniformType(typeStr)
                ?: return ValidationResult.Rejected("Unsupported uniform type: $typeStr")
            parsedUniforms[name] = UniformSpec(name = name, kind = kind, arity = arity)
        }

        val usesTime = "time" in parsedUniforms
        val usesAudio = AUDIO_UNIFORM_NAMES.any { it in parsedUniforms }
        val usesProgress = "progress" in parsedUniforms
        val usesPosition = POSITION_UNIFORM_NAMES.any { it in parsedUniforms }
        val usesLyrics = LYRICS_UNIFORM_NAMES.any { it in parsedUniforms }

        return ValidationResult.Valid(
            sanitizedSource = wrapStraightAlphaGuard(stripped),
            uniforms = parsedUniforms,
            usesTime = usesTime,
            usesAudio = usesAudio,
            usesProgress = usesProgress,
            usesPosition = usesPosition,
            usesLyrics = usesLyrics,
        )
    }

    /**
     * Wraps the validated shader's `main(...)` entry point with a branchless premultiplied-alpha
     * guard. Android's `RuntimeShader` expects premultiplied RGB (`rgb <= a`), whereas some
     * community Mochy shaders (e.g. Kanso `shaders/seek.agsl`) return straight alpha
     * `half4(rgb, a)` with non-zero RGB where `a == 0`, causing additive solid-color artifacts.
     * Already-premultiplied shaders (`rgb <= a`) and opaque shaders (`a == 1`) pass through
     * bit-identically.
     */
    internal fun wrapStraightAlphaGuard(strippedSource: String): String {
        if ("_vibra_user_main" in strippedSource) return strippedSource
        val match = MAIN_DEF_REGEX.find(strippedSource) ?: return strippedSource
        val retType = match.groupValues[1]
        val paramType = match.groupValues[2]
        val paramName = match.groupValues[3]
        val renamed =
            strippedSource.replaceRange(
                match.range,
                "$retType _vibra_user_main($paramType $paramName) {",
            )
        return buildString(renamed.length + 220) {
            append(renamed)
            append('\n')
            append("half4 main(float2 _vp) {\n")
            append("    half4 _vc = half4(_vibra_user_main(")
            append(paramType)
            append("(_vp)));\n")
            append("    half _va = clamp(_vc.a, half(0.0), half(1.0));\n")
            append("    half _vm = max(_vc.r, max(_vc.g, _vc.b));\n")
            append("    return _vm > _va + half(0.004) ? half4(_vc.rgb * _va, _va) : half4(_vc.rgb, _va);\n")
            append("}\n")
        }
    }

    internal fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') i++
                    out.append(' ')
                }
                c == '/' && next == '*' -> {
                    i += 2
                    while (i + 1 < n && !(source[i] == '*' && source[i + 1] == '/')) {
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                    i = (i + 2).coerceAtMost(n)
                    out.append(' ')
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun parseUniformType(typeStr: String): Pair<UniformKind, Int>? =
        when (typeStr) {
            "float", "half" -> UniformKind.FLOAT to 1
            "float2", "half2", "vec2" -> UniformKind.FLOAT to 2
            "float3", "half3", "vec3" -> UniformKind.FLOAT to 3
            "float4", "half4", "vec4" -> UniformKind.FLOAT to 4
            "int" -> UniformKind.INT to 1
            "ivec2" -> UniformKind.INT to 2
            "ivec3" -> UniformKind.INT to 3
            "ivec4" -> UniformKind.INT to 4
            else -> null
        }

    private data class ActiveLoop(
        val braceDepthAfterOpen: Int,
        val tripCount: Int,
        val varName: String,
    )

    /**
     * Validates every `for (...)` header and body:
     * - Requires a braced `{ ... }` body (prevents unbraced nested `for(...) for(...)` bypasses).
     * - Bounds single loop trips `<= 64` and lexically nested product `<= 256`.
     * - Rejects any mutation (`=`, `+=`, `-=`, `*=`, `/=`, `++`, `--`) of active induction vars.
     */
    private fun validateForLoops(code: String): String? {
        val activeLoopStack = ArrayDeque<ActiveLoop>()
        var braceDepth = 0
        var i = 0
        val n = code.length
        while (i < n) {
            val ch = code[i]
            if (ch == '{') {
                braceDepth++
                i++
                continue
            }
            if (ch == '}') {
                braceDepth = (braceDepth - 1).coerceAtLeast(0)
                while (activeLoopStack.isNotEmpty() && activeLoopStack.last().braceDepthAfterOpen > braceDepth) {
                    activeLoopStack.removeLast()
                }
                i++
                continue
            }
            val match = FOR_KEYWORD_REGEX.matchAt(code, i)
            if (match != null) {
                val openParen = match.range.last
                val closeParen = findMatchingParen(code, openParen)
                    ?: return "Unclosed for(...) header"
                val header = code.substring(openParen + 1, closeParen).trim()
                val parsed = computeStaticForHeader(header)
                    ?: return "Unbounded or non-static for(...) loop: $header"
                val (varName, trips) = parsed
                if (trips > MochySkinLimits.MAX_FOR_LOOP_ITERATIONS) {
                    return "for(...) loop trip count $trips exceeds limit ${MochySkinLimits.MAX_FOR_LOOP_ITERATIONS}"
                }
                var product = trips
                for (parent in activeLoopStack) {
                    if (parent.varName == varName) {
                        return "Shadowed for(...) induction variable: $varName"
                    }
                    product *= parent.tripCount
                    if (product > MochySkinLimits.MAX_NESTED_FOR_PRODUCT) {
                        return "Nested for(...) loop product exceeds limit ${MochySkinLimits.MAX_NESTED_FOR_PRODUCT}"
                    }
                }
                var afterParen = closeParen + 1
                while (afterParen < n && code[afterParen].isWhitespace()) afterParen++
                if (afterParen >= n || code[afterParen] != '{') {
                    return "for(...) loop body must be enclosed in braces '{ ... }'"
                }
                val bodyClose = findMatchingBrace(code, afterParen)
                    ?: return "Unclosed for(...) body brace"
                val bodySlice = code.substring(afterParen + 1, bodyClose)
                if (mutatesInductionVar(bodySlice, varName)) {
                    return "for(...) induction variable '$varName' mutated inside loop body"
                }
                activeLoopStack.addLast(
                    ActiveLoop(
                        braceDepthAfterOpen = braceDepth + 1,
                        tripCount = trips,
                        varName = varName,
                    ),
                )
                i = closeParen + 1
                continue
            }
            i++
        }
        return null
    }

    private fun findMatchingBrace(code: String, openIdx: Int): Int? {
        var depth = 0
        for (idx in openIdx until code.length) {
            when (code[idx]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return idx
                }
            }
        }
        return null
    }

    private fun mutatesInductionVar(body: String, varName: String): Boolean {
        val esc = Regex.escape(varName)
        // Match `i++`, `i--`, `++i`, `--i`, `(i)++`, `i = ...` (not `==`), and compound assignments
        // (`+=`, `-=`, `*=`, `/=`, `%=`, `&=`, `|=`, `^=`, `<<=`, `>>=`), including parenthesized lvalues.
        val mutationRegex =
            Regex(
                """(?:\+\+|--)\s*\(*\s*\b$esc\b|\b$esc\b\s*\)*\s*(?:\+\+|--|(?:[+\-*/%&|^]|<<|>>)?=)(?!=)""",
            )
        return mutationRegex.containsMatchIn(body)
    }

    private val NON_RETURN_TYPE_KEYWORDS =
        setOf("if", "for", "while", "switch", "return", "else", "do", "struct", "case", "default")

    private val FUNC_DEF_REGEX =
        Regex(
            """\b([a-zA-Z_][a-zA-Z0-9_]*)\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*\([^;{}]*\)\s*\{""",
        )

    /**
     * Bounds loop-product multiplication across user-defined helper functions (including struct
     * return types and overloaded names) and rejects recursion. Accumulates the saturated sum of
     * loop/call work per function body so fan-out DAGs (`4^10 * 64`) cannot bypass the cap.
     */
    private fun validateFunctionCallGraphLoopProduct(code: String): String? {
        val functions = linkedMapOf<String, MutableList<String>>()
        var searchIdx = 0
        while (searchIdx < code.length) {
            val m = FUNC_DEF_REGEX.find(code, searchIdx) ?: break
            val retType = m.groupValues[1]
            val name = m.groupValues[2]
            if (retType in NON_RETURN_TYPE_KEYWORDS || name in NON_RETURN_TYPE_KEYWORDS) {
                searchIdx = m.range.first + retType.length
                continue
            }
            val openBrace = m.range.last
            val closeBrace = findMatchingBrace(code, openBrace)
                ?: return "Unclosed function brace"
            val body = code.substring(openBrace + 1, closeBrace)
            functions.getOrPut(name) { mutableListOf() }.add(body)
            searchIdx = closeBrace + 1
        }
        if (functions.isEmpty()) return null

        val definedNames = functions.keys
        val memo = hashMapOf<String, Int>()
        val visiting = hashSetOf<String>()

        fun computeMaxProduct(fnName: String): Int {
            memo[fnName]?.let { return it }
            if (!visiting.add(fnName)) return Int.MAX_VALUE // recursion rejected
            val bodies = functions[fnName] ?: run {
                visiting.remove(fnName)
                return 1
            }
            var worstOverload = 1
            for (body in bodies) {
                var totalWork = 0L
                val activeLoopStack = ArrayDeque<Pair<Int, Int>>()
                var braceDepth = 0
                var idx = 0
                val len = body.length
                while (idx < len) {
                    val ch = body[idx]
                    if (ch == '{') {
                        braceDepth++
                        idx++
                        continue
                    }
                    if (ch == '}') {
                        braceDepth = (braceDepth - 1).coerceAtLeast(0)
                        while (activeLoopStack.isNotEmpty() && activeLoopStack.last().first > braceDepth) {
                            activeLoopStack.removeLast()
                        }
                        idx++
                        continue
                    }
                    val forMatch = FOR_KEYWORD_REGEX.matchAt(body, idx)
                    if (forMatch != null) {
                        val closeParen = findMatchingParen(body, forMatch.range.last) ?: break
                        val header = body.substring(forMatch.range.last + 1, closeParen).trim()
                        val trips = computeStaticForHeader(header)?.second ?: 1
                        var prod = trips.coerceAtLeast(1).toLong()
                        for ((_, pTrips) in activeLoopStack) {
                            prod = (prod * pTrips.toLong()).coerceAtMost(Int.MAX_VALUE.toLong())
                        }
                        totalWork = (totalWork + prod).coerceAtMost(Int.MAX_VALUE.toLong())
                        activeLoopStack.addLast((braceDepth + 1) to trips.coerceAtLeast(1))
                        idx = closeParen + 1
                        continue
                    }
                    if (ch.isLetter() || ch == '_') {
                        var end = idx + 1
                        while (end < len && (body[end].isLetterOrDigit() || body[end] == '_')) end++
                        val ident = body.substring(idx, end)
                        var look = end
                        while (look < len && body[look].isWhitespace()) look++
                        if (look < len && body[look] == '(' && ident in definedNames) {
                            val calleeProd = computeMaxProduct(ident)
                            if (calleeProd == Int.MAX_VALUE) {
                                visiting.remove(fnName)
                                return Int.MAX_VALUE
                            }
                            var enclosing = 1L
                            for ((_, pTrips) in activeLoopStack) {
                                enclosing = (enclosing * pTrips.toLong()).coerceAtMost(Int.MAX_VALUE.toLong())
                            }
                            val combined = (enclosing * calleeProd.toLong()).coerceAtMost(Int.MAX_VALUE.toLong())
                            totalWork = (totalWork + combined).coerceAtMost(Int.MAX_VALUE.toLong())
                        }
                        idx = end
                        continue
                    }
                    idx++
                }
                val work = totalWork.coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (work > worstOverload) worstOverload = work
            }
            visiting.remove(fnName)
            memo[fnName] = worstOverload
            return worstOverload
        }

        for (fnName in definedNames) {
            val prod = computeMaxProduct(fnName)
            if (prod == Int.MAX_VALUE) {
                return "Recursive function call detected in AGSL shader: $fnName"
            }
            if (prod > MochySkinLimits.MAX_NESTED_FOR_PRODUCT) {
                return "Cross-function loop product $prod in '$fnName' exceeds limit ${MochySkinLimits.MAX_NESTED_FOR_PRODUCT}"
            }
        }
        return null
    }

    private fun findMatchingParen(code: String, openIdx: Int): Int? {
        var depth = 0
        for (idx in openIdx until code.length) {
            when (code[idx]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return idx
                }
            }
        }
        return null
    }

    private fun computeStaticForHeader(header: String): Pair<String, Int>? {
        val parts = header.split(';')
        if (parts.size != 3) return null
        val initMatch = FOR_INIT_REGEX.matchEntire(parts[0].trim()) ?: return null
        val condMatch = FOR_COND_REGEX.matchEntire(parts[1].trim()) ?: return null
        val initType = initMatch.groupValues[1]
        val varName = initMatch.groupValues[2]
        if (condMatch.groupValues[1] != varName) return null

        val start = initMatch.groupValues[3].toDoubleOrNull() ?: return null
        val op = condMatch.groupValues[2]
        val end = condMatch.groupValues[3].toDoubleOrNull() ?: return null
        if (!start.isFinite() || !end.isFinite()) return null

        val stepPart = parts[2].trim()
        val delta: Double =
            when {
                FOR_INC_POST_REGEX.matches(stepPart) -> {
                    val m = FOR_INC_POST_REGEX.matchEntire(stepPart)!!
                    if (m.groupValues[1] != varName) return null
                    if (m.groupValues[2] == "++") 1.0 else -1.0
                }
                FOR_INC_PRE_REGEX.matches(stepPart) -> {
                    val m = FOR_INC_PRE_REGEX.matchEntire(stepPart)!!
                    if (m.groupValues[2] != varName) return null
                    if (m.groupValues[1] == "++") 1.0 else -1.0
                }
                FOR_INC_ADD_REGEX.matches(stepPart) -> {
                    val m = FOR_INC_ADD_REGEX.matchEntire(stepPart)!!
                    if (m.groupValues[1] != varName) return null
                    val v = m.groupValues[3].toDoubleOrNull() ?: return null
                    if (m.groupValues[2] == "+=") v else -v
                }
                else -> return null
            }

        if (delta == 0.0 || !delta.isFinite()) return null
        // Guard against GPU float/half ULP stagnation (`i + delta == i`) causing infinite loops.
        when (initType) {
            "float" -> {
                if (abs(start) > 4096.0 || abs(end) > 4096.0 || abs(delta) < 0.0625) return null
                val sF = start.toFloat()
                val dF = delta.toFloat()
                if (!sF.isFinite() || !dF.isFinite() || sF + dF == sF) return null
            }
            "half" -> {
                if (abs(start) > 256.0 || abs(end) > 256.0 || abs(delta) < 0.5) return null
            }
            "int" -> {
                if (abs(start) > 1_000_000.0 || abs(end) > 1_000_000.0 || abs(delta) < 1.0) return null
            }
        }
        val tripsDouble: Double =
            when (op) {
                "<" -> {
                    if (delta <= 0.0) return null
                    if (start >= end) 0.0 else ceil((end - start) / delta)
                }
                "<=" -> {
                    if (delta <= 0.0) return null
                    if (start > end) 0.0 else kotlin.math.floor((end - start) / delta) + 1.0
                }
                ">" -> {
                    if (delta >= 0.0) return null
                    if (start <= end) 0.0 else ceil((start - end) / abs(delta))
                }
                ">=" -> {
                    if (delta >= 0.0) return null
                    if (start < end) 0.0 else kotlin.math.floor((start - end) / abs(delta)) + 1.0
                }
                else -> return null
            }
        if (!tripsDouble.isFinite() || tripsDouble < 0.0 || tripsDouble > MochySkinLimits.MAX_FOR_LOOP_ITERATIONS.toDouble()) {
            return null
        }
        return varName to tripsDouble.toInt()
    }
}
